import { describe, expect, it } from "vitest";
import { clampTreeWidth } from "./resizableTree";

describe("workspace tree width", () => {
  it("keeps a usable tree while leaving room for the editor", () => {
    expect(clampTreeWidth(240, 900)).toBe(240);
    expect(clampTreeWidth(80, 900)).toBe(160);
    expect(clampTreeWidth(600, 900)).toBe(420);
    expect(clampTreeWidth(400, 480)).toBe(200);
  });
});
