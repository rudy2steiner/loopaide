import { describe, expect, it } from "vitest";
import { isNearBottom, shouldFollowTranscript } from "./chatScroll";

describe("isNearBottom", () => {
  it("treats the last 80px as sticky", () => {
    expect(isNearBottom({ scrollHeight: 1000, scrollTop: 920, clientHeight: 80 })).toBe(true);
    expect(isNearBottom({ scrollHeight: 1000, scrollTop: 800, clientHeight: 80 })).toBe(false);
  });
});

describe("shouldFollowTranscript", () => {
  it("follows after a session switch even if the user was scrolled up", () => {
    expect(shouldFollowTranscript({ userNearBottom: false, sessionChanged: true })).toBe(true);
  });

  it("stays put when the user is reading older messages", () => {
    expect(shouldFollowTranscript({ userNearBottom: false, sessionChanged: false })).toBe(false);
    expect(shouldFollowTranscript({ userNearBottom: true, sessionChanged: false })).toBe(true);
  });
});
