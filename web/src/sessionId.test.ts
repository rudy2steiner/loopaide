import { describe, expect, it } from "vitest";
import { nativeSessionId, sessionFromList, sessionIdFromSearch, urlWithSessionId, urlWithWorkerSession } from "./sessionId";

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

describe("session URL state", () => {
  it("reads the native sessionId from the query string", () => {
    expect(sessionIdFromSearch("?view=chat&sessionId=f0d4b773-cf5f-414f-a914-121181a5bc6b")).toBe(
      "f0d4b773-cf5f-414f-a914-121181a5bc6b",
    );
    expect(sessionIdFromSearch("?sessionId=foo%3Abar")).toBe("foo:bar");
  });

  it("writes sessionId without dropping other URL state", () => {
    expect(urlWithSessionId("http://127.0.0.1:8787/?view=chat#composer", "foo:bar")).toBe(
      "/?view=chat&sessionId=foo%3Abar#composer",
    );
  });

  it("removes only sessionId for a new conversation", () => {
    expect(urlWithSessionId("/?view=chat&sessionId=old#composer", null)).toBe("/?view=chat#composer");
  });

  it("prefers the URL session over the latest conversation", () => {
    const sessions = [
      { workerId: "cursor:latest", kind: "cursor", cwd: "", lastAt: "2026-08-20T12:00:00Z" },
      { workerId: "codex:requested", kind: "codex", cwd: "", lastAt: "2026-08-19T12:00:00Z" },
    ];

    expect(sessionFromList(sessions, "requested")?.workerId).toBe("codex:requested");
  });

  it("resolves a pre-bind local session id to the canonical session", () => {
    const sessions = [
      {
        workerId: "qodercli:native-session",
        pending: "local-session",
        kind: "qodercli",
        cwd: "/tmp/project",
      },
    ];

    expect(sessionFromList(sessions, "local-session")).toEqual(sessions[0]);
  });

  it("writes only the native id from an internal workerId", () => {
    expect(urlWithWorkerSession("http://127.0.0.1:8787/", "cursor:f0d4-1234")).toBe(
      "/?sessionId=f0d4-1234",
    );
  });
});
