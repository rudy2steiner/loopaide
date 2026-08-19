import { afterEach, describe, expect, it, vi } from "vitest";
import { copyText } from "./copyText";

describe("copyText", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("writes the native id through the clipboard API", async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal("navigator", { clipboard: { writeText } });

    await expect(copyText("abc-def")).resolves.toBe(true);
    expect(writeText).toHaveBeenCalledWith("abc-def");
  });

  it("falls back to execCommand when clipboard write is missing", async () => {
    vi.stubGlobal("navigator", {});
    const el = {
      value: "",
      setAttribute: vi.fn(),
      style: {} as CSSStyleDeclaration,
      select: vi.fn(),
    };
    const doc = {
      createElement: vi.fn(() => el),
      body: { appendChild: vi.fn(), removeChild: vi.fn() },
      execCommand: vi.fn(() => true),
    };
    vi.stubGlobal("document", doc);

    await expect(copyText("sess-1")).resolves.toBe(true);
    expect(el.value).toBe("sess-1");
    expect(el.select).toHaveBeenCalled();
    expect(doc.execCommand).toHaveBeenCalledWith("copy");
    expect(doc.body.removeChild).toHaveBeenCalledWith(el);
  });
});
