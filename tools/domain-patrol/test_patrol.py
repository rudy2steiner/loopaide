import csv
import sys
from datetime import date, datetime
from pathlib import Path
from types import SimpleNamespace

import pytest

import patrol


def test_missing_domains_file_exits_1(tmp_path: Path) -> None:
    code = patrol.run(tmp_path, lookup=lambda d: {})
    assert code == 1


def test_empty_domains_file_exits_1(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("\n# comment only\n  \n", encoding="utf-8")
    code = patrol.run(tmp_path, lookup=lambda d: {})
    assert code == 1


def test_invalid_domain_line_exits_1(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("not a domain\n", encoding="utf-8")
    code = patrol.run(tmp_path, lookup=lambda d: {})
    assert code == 1


def test_url_line_is_format_error(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("https://example.com\n", encoding="utf-8")
    code = patrol.run(tmp_path, lookup=lambda d: {})
    assert code == 1


def test_ok_when_more_than_30_days_left(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("example.com\n", encoding="utf-8")

    def lookup(_domain: str) -> dict:
        return {"expiry_date": date(2026, 12, 1), "registrar": "Example Registrar"}

    code = patrol.run(tmp_path, lookup=lookup, today=date(2026, 8, 19), sleep_fn=lambda _: None)
    assert code == 0
    records = patrol.read_json(tmp_path / "result.json")
    assert records == [
        {
            "domain": "example.com",
            "expiry_date": "2026-12-01",
            "registrar": "Example Registrar",
            "days_left": 104,
            "status": "OK",
        }
    ]


def test_alert_when_30_or_fewer_days_left(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("soon.example\n", encoding="utf-8")

    def lookup(_domain: str) -> dict:
        return {"expiry_date": datetime(2026, 9, 18, 12, 0, 0), "registrar": "Namecheap"}

    code = patrol.run(tmp_path, lookup=lookup, today=date(2026, 8, 19), sleep_fn=lambda _: None)
    assert code == 0
    record = patrol.read_json(tmp_path / "result.json")[0]
    assert record["days_left"] == 30
    assert record["status"] == "ALERT"
    assert record["expiry_date"] == "2026-09-18"


def test_expired_domain_is_alert(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("expired.example\n", encoding="utf-8")

    def lookup(_domain: str) -> dict:
        return {"expiry_date": date(2026, 1, 1), "registrar": "GoDaddy"}

    record = _one(tmp_path, lookup, today=date(2026, 8, 19))
    assert record["days_left"] == -230
    assert record["status"] == "ALERT"


def test_whois_none_result_is_unknown_and_exits_0(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    (tmp_path / "domains.txt").write_text("opaque.example\n", encoding="utf-8")

    monkeypatch.setitem(sys.modules, "whois", SimpleNamespace(whois=lambda _domain: None))

    code = patrol.run(tmp_path, today=date(2026, 8, 19), sleep_fn=lambda _: None)

    assert code == 0
    record = patrol.read_json(tmp_path / "result.json")[0]
    assert record["status"] == "UNKNOWN"
    assert record["days_left"] is None
    assert record["expiry_date"] is None
    assert record["registrar"] == ""


def test_whois_timeout_is_unknown_and_exits_0(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    (tmp_path / "domains.txt").write_text("fail.example\n", encoding="utf-8")

    def timeout(_domain: str) -> None:
        raise RuntimeError("whois timeout")

    monkeypatch.setitem(sys.modules, "whois", SimpleNamespace(whois=timeout))

    code = patrol.run(tmp_path, today=date(2026, 8, 19), sleep_fn=lambda _: None)

    assert code == 0
    record = patrol.read_json(tmp_path / "result.json")[0]
    assert record["status"] == "UNKNOWN"
    assert record["days_left"] is None
    assert record["expiry_date"] is None


def test_list_of_expiry_dates_uses_earliest(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("multi.example\n", encoding="utf-8")

    def lookup(_domain: str) -> dict:
        return {
            "expiry_date": [date(2027, 1, 1), date(2026, 9, 1)],
            "registrar": ["First", "Second"],
        }

    record = _one(tmp_path, lookup, today=date(2026, 8, 19))
    assert record["expiry_date"] == "2026-09-01"
    assert record["days_left"] == 13
    assert record["status"] == "ALERT"
    assert record["registrar"] == "First"


def test_skips_blank_lines_and_comments(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text(
        "# header\n\nexample.com\n  \n# skip me\nalert.example\n",
        encoding="utf-8",
    )
    seen: list[str] = []

    def lookup(domain: str) -> dict:
        seen.append(domain)
        return {"expiry_date": date(2027, 1, 1), "registrar": "R"}

    code = patrol.run(tmp_path, lookup=lookup, today=date(2026, 8, 19), sleep_fn=lambda _: None)
    assert code == 0
    assert seen == ["example.com", "alert.example"]


def test_writes_json_and_csv_with_expected_schema(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text("a.example\nb.example\n", encoding="utf-8")

    def lookup(domain: str) -> dict:
        if domain == "a.example":
            return {"expiry_date": date(2026, 8, 20), "registrar": "A Inc"}
        return {"expiry_date": None, "registrar": ""}

    code = patrol.run(tmp_path, lookup=lookup, today=date(2026, 8, 19), sleep_fn=lambda _: None)

    assert code == 0
    expected_json = [
        {
            "domain": "a.example",
            "expiry_date": "2026-08-20",
            "registrar": "A Inc",
            "days_left": 1,
            "status": "ALERT",
        },
        {
            "domain": "b.example",
            "expiry_date": None,
            "registrar": "",
            "days_left": None,
            "status": "UNKNOWN",
        },
    ]
    assert patrol.read_json(tmp_path / "result.json") == expected_json

    with (tmp_path / "result.csv").open(newline="", encoding="utf-8") as handle:
        reader = csv.DictReader(handle)
        assert reader.fieldnames == [
            "domain",
            "expiry_date",
            "registrar",
            "days_left",
            "status",
        ]
        assert list(reader) == [
            {
                "domain": "a.example",
                "expiry_date": "2026-08-20",
                "registrar": "A Inc",
                "days_left": "1",
                "status": "ALERT",
            },
            {
                "domain": "b.example",
                "expiry_date": "",
                "registrar": "",
                "days_left": "",
                "status": "UNKNOWN",
            },
        ]


def test_summary_lists_alerts_unknowns_and_counts(tmp_path: Path) -> None:
    (tmp_path / "domains.txt").write_text(
        "ok.example\nalert.example\nunknown.example\n",
        encoding="utf-8",
    )

    def lookup(domain: str) -> dict:
        if domain == "ok.example":
            return {"expiry_date": date(2027, 1, 1), "registrar": "R"}
        if domain == "alert.example":
            return {"expiry_date": date(2026, 8, 25), "registrar": "R"}
        return {"expiry_date": None, "registrar": "R"}

    patrol.run(tmp_path, lookup=lookup, today=date(2026, 8, 19), sleep_fn=lambda _: None)
    summary = (tmp_path / "summary.md").read_text(encoding="utf-8")
    assert "alert.example" in summary
    assert "unknown.example" in summary
    assert "ok.example" not in summary.split("## UNKNOWN")[0].split("## ALERT")[1]
    assert "total: 3" in summary
    assert "ALERT: 1" in summary
    assert "UNKNOWN: 1" in summary
    assert "OK: 1" in summary


def test_sleeps_between_lookups(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("WHOIS_SLEEP_SECONDS", "2.5")
    (tmp_path / "domains.txt").write_text("a.example\nb.example\nc.example\n", encoding="utf-8")
    sleeps: list[float] = []

    patrol.run(
        tmp_path,
        lookup=lambda d: {"expiry_date": date(2027, 1, 1), "registrar": "R"},
        today=date(2026, 8, 19),
        sleep_fn=sleeps.append,
    )
    assert sleeps == [2.5, 2.5]


def test_default_sleep_is_1_5(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("WHOIS_SLEEP_SECONDS", raising=False)
    (tmp_path / "domains.txt").write_text("a.example\nb.example\n", encoding="utf-8")
    sleeps: list[float] = []
    patrol.run(
        tmp_path,
        lookup=lambda d: {"expiry_date": date(2027, 1, 1), "registrar": "R"},
        today=date(2026, 8, 19),
        sleep_fn=sleeps.append,
    )
    assert sleeps == [1.5]


def _one(tmp_path: Path, lookup, today: date) -> dict:
    code = patrol.run(tmp_path, lookup=lookup, today=today, sleep_fn=lambda _: None)
    assert code == 0
    return patrol.read_json(tmp_path / "result.json")[0]
