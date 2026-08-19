import { describe, expect, it } from "vitest";
import { fileIconKind } from "./fileIcons";

describe("fileIconKind", () => {
  it("uses java and html glyphs for those extensions", () => {
    expect(fileIconKind("src/App.java")).toBe("java");
    expect(fileIconKind("index.html")).toBe("html");
    expect(fileIconKind("page.HTM")).toBe("html");
  });

  it("recognizes Cursor-style special files", () => {
    expect(fileIconKind("pom.xml")).toBe("maven");
    expect(fileIconKind("package.json")).toBe("npm");
    expect(fileIconKind("tsconfig.json")).toBe("ts");
    expect(fileIconKind("vite.config.ts")).toBe("vite");
    expect(fileIconKind(".gitignore")).toBe("git");
    expect(fileIconKind("mvnw")).toBe("maven");
    expect(fileIconKind("mvnw.cmd")).toBe("windows");
  });

  it("colors common folders", () => {
    expect(fileIconKind("src", { dir: true })).toBe("folder-src");
    expect(fileIconKind("public", { dir: true })).toBe("folder-public");
    expect(fileIconKind("test", { dir: true })).toBe("folder-test");
    expect(fileIconKind("docs", { dir: true })).toBe("folder");
    expect(fileIconKind("docs", { dir: true, open: true })).toBe("folder-open");
  });
});
