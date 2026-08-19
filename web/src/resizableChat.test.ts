import { describe, expect, it } from "vitest";
import { clampChatWidth, widthAfterContainerResize } from "./resizableChat";

describe("chat sidebar width", () => {
  it("uses a wider default while preserving workspace room", () => {
    expect(clampChatWidth(480, 1400)).toBe(480);
    expect(clampChatWidth(900, 1400)).toBe(720);
    expect(clampChatWidth(200, 1400)).toBe(380);
    expect(clampChatWidth(700, 1100)).toBe(580);
  });

  it("does not reclamp from container observations while the user is dragging", () => {
    expect(widthAfterContainerResize(600, 1100, 1400, true)).toBeNull();
  });

  it("ignores duplicate container sizes so layout cannot fight the drag", () => {
    expect(widthAfterContainerResize(600, 1400, 1400, false)).toBeNull();
  });

  it("reclamps the desired width when the window actually shrinks", () => {
    expect(widthAfterContainerResize(700, 1100, 1400, false)).toBe(580);
  });
});
