import { describe, expect, it } from "vitest";
import { gitLetter, splitChanges } from "./gitChanges";

describe("gitLetter", () => {
  it("maps porcelain to a single letter", () => {
    expect(gitLetter(" M")).toBe("M");
    expect(gitLetter("M ")).toBe("M");
    expect(gitLetter("A ")).toBe("A");
    expect(gitLetter(" D")).toBe("D");
    expect(gitLetter("??")).toBe("U");
    expect(gitLetter("R ")).toBe("R");
  });
});

describe("splitChanges", () => {
  it("puts index vs worktree into staged and unstaged", () => {
    expect(splitChanges([{ path: "a", status: " M" }])).toEqual({
      staged: [],
      unstaged: [{ path: "a", status: " M" }],
    });
    expect(splitChanges([{ path: "b", status: "M " }])).toEqual({
      staged: [{ path: "b", status: "M " }],
      unstaged: [],
    });
    expect(splitChanges([{ path: "c", status: "MM" }])).toEqual({
      staged: [{ path: "c", status: "MM" }],
      unstaged: [{ path: "c", status: "MM" }],
    });
    expect(splitChanges([{ path: "d", status: "??" }])).toEqual({
      staged: [],
      unstaged: [{ path: "d", status: "??" }],
    });
  });
});
