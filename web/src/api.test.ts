import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getLogs, getSessions, getSkills, listWorkspace, pickDirectory, sendChat, setSessionCwd, uploadInboxImage } from "./api";

type FetchFn = typeof fetch;

function jsonResponse(body: unknown, contentType = "application/json"): Response {
  return {
    ok: true,
    status: 200,
    headers: { get: (name: string) => (name.toLowerCase() === "content-type" ? contentType : null) },
    json: async () => body,
    text: async () => JSON.stringify(body),
  } as Response;
}

describe("session chat API client", () => {
  const fetchMock = vi.fn<FetchFn>();

  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal("fetch", fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("loads logs by workerId without loopId or target=main", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ events: [], activity: "" }));
    await getLogs({ workerId: "cursor:sess-1" });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toContain("/api/logs?");
    expect(url).toContain("workerId=cursor%3Asess-1");
    expect(url).not.toContain("loopId=");
    expect(url).not.toContain("target=");
  });

  it("keeps acting tool cards that have path/activity but no text", async () => {
    fetchMock.mockResolvedValue(
      jsonResponse({
        events: [
          { role: "user", text: "实现 truncate_number" },
          {
            role: "tool",
            type: "tool.started",
            tool: "read",
            path: "/tmp/truncate_number.py",
            activity: "Reading /tmp/truncate_number.py",
          },
          {
            role: "tool",
            type: "tool.started",
            tool: "edit",
            path: "/tmp/truncate_number.py",
            activity: "Writing /tmp/truncate_number.py",
          },
          { role: "assistant", text: "已写好" },
        ],
      }),
    );
    const snap = await getLogs({ workerId: "cursor:sess-1" });
    expect(snap.events.map((event) => event.tool || event.role)).toEqual([
      "user",
      "read",
      "edit",
      "assistant",
    ]);
  });

  it("loads logs by sessionId without loopId", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ events: [] }));
    await getLogs({ sessionId: "sess-1" });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toContain("sessionId=sess-1");
    expect(url).not.toContain("loopId=");
  });

  it("keeps the local session alias returned by the session registry", async () => {
    fetchMock.mockResolvedValue(
      jsonResponse({
        sessions: [
          {
            workerId: "qodercli:native-session",
            pending: "local-session",
            kind: "qodercli",
            cwd: "/tmp/project",
          },
        ],
      }),
    );

    const result = await getSessions();

    expect(result.sessions[0]?.pending).toBe("local-session");
  });

  it("keeps loop log queries working", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ events: [] }));
    await getLogs({ loopId: "l1", target: "main" });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toContain("loopId=l1");
    expect(url).toContain("target=main");
  });

  it("sends chat with workerId/kind/cwd and no loopId", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ text: "ok" }));
    await sendChat("hello", () => undefined, {
      workerId: "cursor:sess-1",
      kind: "cursor",
      cwd: "/tmp/proj",
      messageId: "msg-client-1",
    });
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    const payload = JSON.parse(String(init.body));
    expect(payload).toMatchObject({
      message: "hello",
      workerId: "cursor:sess-1",
      kind: "cursor",
      cwd: "/tmp/proj",
      messageId: "msg-client-1",
    });
    expect(payload).not.toHaveProperty("loopId");
  });

  it("still sends loopId for loop detail chat", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ text: "ok" }));
    await sendChat("hello", () => undefined, { loopId: "l1" });
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    const payload = JSON.parse(String(init.body));
    expect(payload).toEqual({ message: "hello", loopId: "l1" });
  });

  it("lists workspace files by cwd without taskId", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ cwd: "/tmp/proj", entries: [] }));
    await listWorkspace("", { cwd: "/tmp/proj" });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toContain("/api/files?");
    expect(url).toContain("cwd=%2Ftmp%2Fproj");
    expect(url).not.toContain("taskId=");
  });

  it("loads skills by sessionId without loopId", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ skills: [] }));
    await getSkills(undefined, undefined, { sessionId: "sess-1", cwd: "/tmp/proj" });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toContain("/api/skills?");
    expect(url).toContain("sessionId=sess-1");
    expect(url).toContain("cwd=%2Ftmp%2Fproj");
    expect(url).not.toContain("loopId=");
  });

  it("binds session cwd without creating a loop", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ workerId: "cursor:s1", kind: "cursor", cwd: "/tmp/proj" }));
    const row = await setSessionCwd("cursor:s1", "/tmp/proj");
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect(String(fetchMock.mock.calls[0]?.[0])).toContain("/api/sessions/cwd");
    expect(JSON.parse(String(init.body))).toEqual({ workerId: "cursor:s1", cwd: "/tmp/proj" });
    expect(row.cwd).toBe("/tmp/proj");
  });

  it("opens the native directory picker at the current workspace", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ path: "/tmp/proj", cancelled: false }));

    const picked = await pickDirectory("/tmp/current");

    expect(String(fetchMock.mock.calls[0]?.[0])).toBe("/api/directories/pick");
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect(JSON.parse(String(init.body))).toEqual({ path: "/tmp/current" });
    expect(picked).toEqual({ path: "/tmp/proj", cancelled: false });
  });

  it("uploads inbox images as writeb64 under the workspace cwd", async () => {
    fetchMock.mockResolvedValue(jsonResponse({ path: "inbox/a.png", abs: "/tmp/proj/inbox/a.png", cwd: "/tmp/proj" }));
    const saved = await uploadInboxImage({
      path: "inbox/a.png",
      bytes: "AAAA",
      cwd: "/tmp/proj",
      workerId: "cursor:s1",
    });
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect(String(fetchMock.mock.calls[0]?.[0])).toContain("/api/file");
    expect(JSON.parse(String(init.body))).toEqual({
      op: "writeb64",
      path: "inbox/a.png",
      text: "AAAA",
      cwd: "/tmp/proj",
      workerId: "cursor:s1",
    });
    expect(saved.abs).toBe("/tmp/proj/inbox/a.png");
  });
});
