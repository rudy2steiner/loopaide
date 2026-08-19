#!/usr/bin/env python3
"""Query WHOIS for domains in domains.txt and write expiry reports."""

from __future__ import annotations

import csv
import json
import os
import re
import sys
import time
from datetime import date, datetime
from pathlib import Path
from typing import Any, Callable

DOMAIN_RE = re.compile(
    r"^(?=.{1,253}$)"
    r"(?!-)[A-Za-z0-9-]{1,63}(?<!-)"
    r"(?:\.(?!-)[A-Za-z0-9-]{1,63}(?<!-))+$"
)

Lookup = Callable[[str], dict[str, Any]]
SleepFn = Callable[[float], None]


class DomainListError(Exception):
    pass


def load_domains(path: Path) -> list[str]:
    if not path.is_file():
        raise DomainListError(f"missing {path.name}")
    domains: list[str] = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if not DOMAIN_RE.match(line):
            raise DomainListError(f"invalid domain: {line}")
        domains.append(line)
    if not domains:
        raise DomainListError("no domains")
    return domains


def to_date(value: Any) -> date | None:
    if value is None or value == "":
        return None
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    if isinstance(value, (list, tuple)):
        dates = [parsed for item in value if (parsed := to_date(item)) is not None]
        return min(dates) if dates else None
    if isinstance(value, str):
        text = value.strip()
        try:
            return date.fromisoformat(text[:10])
        except ValueError:
            return None
    return None


def first_text(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, (list, tuple)):
        for item in value:
            text = first_text(item)
            if text:
                return text
        return ""
    return str(value).strip()


def classify(domain: str, raw: dict[str, Any], today: date) -> dict[str, Any]:
    expiry = to_date(raw.get("expiry_date"))
    registrar = first_text(raw.get("registrar"))
    if expiry is None:
        return {
            "domain": domain,
            "expiry_date": None,
            "registrar": registrar,
            "days_left": None,
            "status": "UNKNOWN",
        }
    days_left = (expiry - today).days
    return {
        "domain": domain,
        "expiry_date": expiry.isoformat(),
        "registrar": registrar,
        "days_left": days_left,
        "status": "ALERT" if days_left <= 30 else "OK",
    }


def lookup_whois(domain: str) -> dict[str, Any]:
    import whois

    record = whois.whois(domain)
    expiry = getattr(record, "expiration_date", None)
    if expiry is None and isinstance(record, dict):
        expiry = record.get("expiration_date") or record.get("expiry_date")
    registrar = getattr(record, "registrar", None)
    if registrar is None and isinstance(record, dict):
        registrar = record.get("registrar")
    return {"expiry_date": expiry, "registrar": registrar}


def sleep_seconds() -> float:
    return float(os.environ.get("WHOIS_SLEEP_SECONDS", "1.5"))


def write_json(path: Path, records: list[dict[str, Any]]) -> None:
    path.write_text(json.dumps(records, indent=2) + "\n", encoding="utf-8")


def read_json(path: Path) -> list[dict[str, Any]]:
    return json.loads(path.read_text(encoding="utf-8"))


def write_csv(path: Path, records: list[dict[str, Any]]) -> None:
    fields = ["domain", "expiry_date", "registrar", "days_left", "status"]
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        for record in records:
            row = {field: record[field] for field in fields}
            if row["expiry_date"] is None:
                row["expiry_date"] = ""
            if row["days_left"] is None:
                row["days_left"] = ""
            writer.writerow(row)


def write_summary(path: Path, records: list[dict[str, Any]]) -> None:
    alerts = [r for r in records if r["status"] == "ALERT"]
    unknowns = [r for r in records if r["status"] == "UNKNOWN"]
    oks = [r for r in records if r["status"] == "OK"]
    lines = ["# Domain Patrol Summary", "", "## ALERT"]
    for record in alerts:
        lines.append(
            f"- {record['domain']}: {record['days_left']} days left "
            f"(expires {record['expiry_date']})"
        )
    lines.extend(["", "## UNKNOWN"])
    for record in unknowns:
        lines.append(f"- {record['domain']}")
    lines.extend(
        [
            "",
            "## Counts",
            f"- total: {len(records)}",
            f"- ALERT: {len(alerts)}",
            f"- UNKNOWN: {len(unknowns)}",
            f"- OK: {len(oks)}",
            "",
        ]
    )
    path.write_text("\n".join(lines), encoding="utf-8")


def inspect_domain(domain: str, lookup: Lookup, today: date) -> dict[str, Any]:
    try:
        raw = lookup(domain)
    except Exception:
        raw = {"expiry_date": None, "registrar": ""}
    return classify(domain, raw, today)


def run(
    base_dir: Path,
    lookup: Lookup | None = None,
    today: date | None = None,
    sleep_fn: SleepFn | None = None,
) -> int:
    try:
        domains = load_domains(base_dir / "domains.txt")
    except DomainListError:
        return 1
    query = lookup or lookup_whois
    day = today or date.today()
    pause = sleep_fn or time.sleep
    interval = sleep_seconds()
    records: list[dict[str, Any]] = []
    for index, domain in enumerate(domains):
        if index:
            pause(interval)
        records.append(inspect_domain(domain, query, day))
    write_json(base_dir / "result.json", records)
    write_csv(base_dir / "result.csv", records)
    write_summary(base_dir / "summary.md", records)
    return 0


def main() -> int:
    return run(Path(__file__).resolve().parent)


if __name__ == "__main__":
    raise SystemExit(main())
