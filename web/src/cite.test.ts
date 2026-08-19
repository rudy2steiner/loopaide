import { describe, expect, it } from "vitest";
import {
  atQuery,
  citeFromClick,
  citeFromSelection,
  citeEditorToken,
  citeSurface,
  filterCiteFiles,
  formatCite,
  insertAtMarker,
  insertCiteToken,
  parseCite,
} from "./cite";

describe("cite helpers", () => {
  it("click inserts path:line without @", () => {
    expect(citeFromClick("src/Auth.java", 88)).toBe("src/Auth.java:88");
    const next = insertCiteToken("请看", "src/Auth.java:88");
    expect(next.text).toBe("请看 src/Auth.java:88");
    expect(next.caret).toBe(next.text.length);
  });

  it("Mod+L cites selection as path:start-end", () => {
    expect(citeFromSelection("src/Auth.java", 10, 12)).toBe("src/Auth.java:10-12");
    expect(formatCite("src/Auth.java", 10, 12)).toBe("src/Auth.java:10-12");
    expect(parseCite("src/Auth.java:10-12")).toEqual({
      path: "src/Auth.java",
      start: 10,
      end: 12,
    });
  });

  it("still parses a legacy @ prefix", () => {
    expect(parseCite("@src/Auth.java:10-12")).toEqual({
      path: "src/Auth.java",
      start: 10,
      end: 12,
    });
  });

  it("shift-click uses the anchor range", () => {
    expect(citeFromClick("a.ts", 5, true, 3)).toBe("a.ts:3-5");
  });

  it("terminal cite is the same path:line token as chat, not file contents", () => {
    expect(citeEditorToken("src/Auth.java", { startLine: 2, endLine: 2, empty: true }, 2)).toBe(
      "src/Auth.java:2",
    );
    expect(citeEditorToken("src/Auth.java", { startLine: 1, endLine: 3, empty: false }, 1)).toBe(
      "src/Auth.java:1-3",
    );
  });

  it("⌘L follows Chat, or the terminal when that panel is open", () => {
    expect(citeSurface(false)).toBe("chat");
    expect(citeSurface(true)).toBe("term");
  });
});

describe("composer @ shortcut", () => {
  it("reads the query after @ at the caret", () => {
    expect(atQuery("@src", 4)).toBe("src");
    expect(atQuery("看 @go", 5)).toBe("go");
    expect(atQuery("看 @", 3)).toBe("");
  });

  it("ignores @ that is not a standalone shortcut", () => {
    expect(atQuery("hello", 5)).toBeNull();
    expect(atQuery("看 @src 后面", 8)).toBeNull();
    expect(atQuery("user@host", 5)).toBeNull();
  });

  it("replaces the active @ token with a relative path", () => {
    const next = insertCiteToken("看 @src", "src/Auth.java", 5);
    expect(next.text).toBe("看 src/Auth.java");
    expect(next.caret).toBe("看 src/Auth.java".length);
  });

  it("toolbar @ inserts the shortcut when none is active", () => {
    expect(insertAtMarker("请看", 2)).toEqual({ text: "请看 @", caret: 4 });
    expect(insertAtMarker("请看 @s", 6).text).toBe("请看 @s");
  });

  it("filters workspace files by the @ query", () => {
    const files = [{ path: "src/Auth.java" }, { path: "src/App.tsx" }, { path: "README.md" }];
    expect(filterCiteFiles(files, "auth").map((f) => f.path)).toEqual(["src/Auth.java"]);
    expect(filterCiteFiles(files, "SRC").map((f) => f.path)).toEqual(["src/Auth.java", "src/App.tsx"]);
  });
});
