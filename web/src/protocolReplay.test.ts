import { describe, expect, it } from "vitest";
import { codexComplexSse } from "./fixtures/codex-complex-sse";
import { qoderComplexSse } from "./fixtures/qoder-complex-sse";
import { replaySse } from "./protocolReplay";

describe("native protocol SSE replay", () => {
  it("folds Qoder tool lifecycle into visible cards in event order", () => {
    const items = replaySse(qoderComplexSse);
    expect(items.filter((item) => item.role === "tool")).toHaveLength(2);
    expect(items.filter((item) => item.role === "tool").map((item) => item.callId)).toEqual([
      "qoder-call-1",
      "qoder-call-2",
    ]);
    expect(items.find((item) => item.callId === "qoder-call-1")?.durationMs).toBe(1200);
    expect(items.at(-1)?.text).toBe("分析完成");
  });

  it("does not duplicate Codex complete assistant snapshots", () => {
    const items = replaySse(codexComplexSse);
    expect(items.filter((item) => item.role === "tool")).toHaveLength(2);
    expect(items.filter((item) => item.role === "assistant").map((item) => item.text)).toEqual([
      "我先加载工作区信息。",
      "已完成协议链路分析。",
    ]);
  });
});
