import { describe, expect, it } from "vitest";
import { gitTabLabel, showsGitDiff } from "./workspacePane";

describe("showsGitDiff", () => {
  it("only the git tab opens a diff", () => {
    expect(showsGitDiff("git")).toBe(true);
    expect(showsGitDiff("files")).toBe(false);
    expect(showsGitDiff("search")).toBe(false);
  });
});

describe("gitTabLabel", () => {
  it("includes the dirty file count", () => {
    expect(gitTabLabel(0)).toBe("Git");
    expect(gitTabLabel(123)).toBe("Git 123");
  });
});
