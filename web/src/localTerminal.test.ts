import { describe, expect, it } from "vitest";
import {
  clampTermHeight,
  nextTermId,
  pasteIntoTerm,
  registerTermPaste,
  resolveTermPasteTarget,
  shellPtyQuery,
} from "./localTerminal";

describe("local terminal helpers", () => {
  it("builds a shell pty query for a loop tab", () => {
    expect(shellPtyQuery("loop-1", "2")).toBe("loopId=loop-1&target=shell&termId=2");
  });

  it("allocates the next unused terminal id", () => {
    expect(nextTermId([])).toBe("1");
    expect(nextTermId(["1"])).toBe("2");
    expect(nextTermId(["1", "3"])).toBe("2");
  });

  it("clamps terminal height inside the editor column", () => {
    expect(clampTermHeight(220, 800)).toBe(220);
    expect(clampTermHeight(20, 800)).toBe(96);
    expect(clampTermHeight(900, 800)).toBe(440);
  });

  it("routes a paste to the registered terminal, including a pending paste before mount", () => {
    const received: string[] = [];
    expect(pasteIntoTerm("loopId=a&target=shell&termId=1", "beta")).toBe(false);
    const unreg = registerTermPaste("loopId=a&target=shell&termId=1", (text) => {
      received.push(text);
    });
    expect(received).toEqual(["beta"]);
    expect(pasteIntoTerm("loopId=a&target=shell&termId=1", "gamma")).toBe(true);
    expect(received).toEqual(["beta", "gamma"]);
    unreg();
    expect(pasteIntoTerm("loopId=a&target=shell&termId=1", "delta")).toBe(false);
  });

  it("keeps a pending paste if the terminal is not ready and remounts", () => {
    const key = "loopId=b&target=shell&termId=1";
    expect(pasteIntoTerm(key, "README.md:12")).toBe(false);
    const first = registerTermPaste(key, () => false);
    first();
    const received: string[] = [];
    registerTermPaste(key, (text) => {
      received.push(text);
    });
    expect(received).toEqual(["README.md:12"]);
  });

  it("opens tab 1 when no terminal exists, otherwise pastes into the active tab", () => {
    expect(resolveTermPasteTarget("L", [], "9")).toEqual({
      ids: ["1"],
      active: "1",
      key: "loopId=L&target=shell&termId=1",
    });
    expect(resolveTermPasteTarget("L", ["1", "2"], "2", { "2": "src" })).toEqual({
      ids: ["1", "2"],
      active: "2",
      key: "loopId=L&target=shell&termId=2&dir=src",
    });
  });
});
