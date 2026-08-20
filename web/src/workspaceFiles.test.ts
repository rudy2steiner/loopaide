import { describe, expect, it } from "vitest";
import { ancestorDirs, joinPath, parentDir, pickDefaultFile, validFileName, treeMenuItems, workspaceCopyPaths, workspaceRelPath } from "./workspaceFiles";

describe("pickDefaultFile", () => {
  it("prefers README.md over other root files", () => {
    expect(
      pickDefaultFile([
        { path: "src", name: "src", dir: true },
        { path: "package.json", name: "package.json" },
        { path: "README.md", name: "README.md" },
      ]),
    ).toBe("README.md");
  });

  it("accepts README without an extension", () => {
    expect(pickDefaultFile([{ path: "README", name: "README" }, { path: "LICENSE", name: "LICENSE" }])).toBe(
      "README",
    );
  });

  it("matches readme.md case-insensitively", () => {
    expect(pickDefaultFile([{ path: "readme.md", name: "readme.md" }])).toBe("readme.md");
  });

  it("opens the first root file when there is no README", () => {
    expect(
      pickDefaultFile([
        { path: "src", name: "src", dir: true },
        { path: "package.json", name: "package.json" },
        { path: "LICENSE", name: "LICENSE" },
      ]),
    ).toBe("package.json");
  });

  it("returns undefined when the root has only directories", () => {
    expect(pickDefaultFile([{ path: "src", name: "src", dir: true }])).toBeUndefined();
  });

  it("does not override an already selected file", () => {
    expect(
      pickDefaultFile([{ path: "README.md", name: "README.md" }], "src/App.tsx"),
    ).toBeUndefined();
  });
});

describe("workspace path helpers", () => {
  it("joins and splits tree paths", () => {
    expect(parentDir("src/A.java")).toBe("src");
    expect(parentDir("A.java")).toBe("");
    expect(joinPath("src", "A.java")).toBe("src/A.java");
    expect(joinPath("", "A.java")).toBe("A.java");
    expect(ancestorDirs("src/main/A.java")).toEqual(["", "src", "src/main"]);
    expect(ancestorDirs("A.java")).toEqual([""]);
    expect(ancestorDirs("src")).toEqual([""]);
  });

  it("rejects unsafe file names", () => {
    expect(validFileName("A.java")).toBe(true);
    expect(validFileName("..")).toBe(false);
    expect(validFileName("a/b")).toBe(false);
    expect(validFileName("")).toBe(false);
  });

  it("gives the workspace root the same folder actions as nested directories", () => {
    expect(treeMenuItems("", true).map((item) => item.id)).toEqual([
      "new-file",
      "new-folder",
      "terminal",
      "reveal",
      "copy-abs",
      "copy-rel",
    ]);
    expect(treeMenuItems("src", true).map((item) => item.id)).toContain("rename");
    expect(treeMenuItems("src", true).map((item) => item.id)).toContain("delete");
    expect(treeMenuItems("README.md", false).map((item) => item.id)).not.toContain("new-file");
  });

  it("copies the workspace root as cwd and '.'", () => {
    expect(workspaceCopyPaths("/Users/xuandu/mywsp/loop", "")).toEqual({
      abs: "/Users/xuandu/mywsp/loop",
      rel: ".",
    });
    expect(workspaceCopyPaths("/Users/xuandu/mywsp/loop", "src/A.java")).toEqual({
      abs: "/Users/xuandu/mywsp/loop/src/A.java",
      rel: "src/A.java",
    });
  });

  it("turns agent absolute paths into workspace-relative paths", () => {
    expect(workspaceRelPath("/Users/xuandu/mywsp/loop", "/Users/xuandu/mywsp/loop/web/src/ChatUi.tsx")).toBe(
      "web/src/ChatUi.tsx",
    );
    expect(workspaceRelPath("/Users/xuandu/mywsp/loop/", "web/src/ChatUi.tsx")).toBe("web/src/ChatUi.tsx");
    expect(workspaceRelPath("/Users/xuandu/mywsp/loop", "file:///Users/xuandu/mywsp/loop/README.md")).toBe("README.md");
    expect(workspaceRelPath("/tmp/ws", "/tmp/ws")).toBe("");
  });
});
