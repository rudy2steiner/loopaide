import { describe, expect, it } from "vitest";
import { nativeSessionId } from "./sessionId";

describe("nativeSessionId", () => {
  it("strips the first kind: prefix", () => {
    expect(nativeSessionId("cursor:abc-def")).toBe("abc-def");
    expect(nativeSessionId("codex:thread-1")).toBe("thread-1");
  });

  it("keeps extra colons in the native id", () => {
    expect(nativeSessionId("cursor:foo:bar")).toBe("foo:bar");
  });

  it("returns null when the worker id is missing, blank, or has no native part", () => {
    expect(nativeSessionId(null)).toBeNull();
    expect(nativeSessionId(undefined)).toBeNull();
    expect(nativeSessionId("")).toBeNull();
    expect(nativeSessionId("cursor:")).toBeNull();
    expect(nativeSessionId("legacy-session")).toBe("legacy-session");
  });
});
