export const OFFLINE = "无法连接本地服务（127.0.0.1:8787），请确认 daemon 已启动。";

export class ApiError extends Error {
  readonly status: number;
  readonly gaps: Gap[];

  constructor(message: string, status: number, gaps: Gap[] = []) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.gaps = gaps;
  }
}

export type Task = {
  id: string;
  title?: string;
  status?: string;
  assignee?: string;
  kind?: string;
  model?: string;
  workerId?: string;
  control?: string;
  cwd?: string;
  lastEvent?: string;
  activity?: string;
  dependsOn?: string[];
  stage?: string;
  prompt?: string;
  queue?: string[];
  queueLength?: number;
  pid?: number | null;
};

export type StageInfo = {
  id?: string;
  status?: string;
  stale?: boolean;
};

export type Gap = string | { code?: string; message?: string };

export type Loop = {
  id: string;
  goal?: string;
  workspace?: string;
  status?: string;
  mainAgent?: string;
  mainControl?: string;
  mainWorkerId?: string;
  notes?: string;
  activity?: string;
  tasks?: Task[];
  stages?: StageInfo[];
  currentStage?: string;
  round?: number;
  applyReady?: boolean;
  gaps?: Gap[];
  triggered?: boolean;
  triggerAt?: string;
  archived?: boolean;
  chatQueue?: unknown[];
  chatQueueLength?: number;
  queueLength?: number;
};

export type AppState = {
  currentLoopId?: string | null;
  loops: Loop[];
  workers?: Record<string, unknown>;
};

export type AgentInfo = {
  kind: string;
  discovered?: boolean;
  selectableAsMain?: boolean;
  binary?: string;
};

export type AgentsSnapshot = {
  mainAgents: AgentInfo[];
  subAgents: AgentInfo[];
};

export type SkillInfo = {
  id: string;
  name: string;
  description: string;
  agentKind: string;
  sourcePath: string;
  sourceDir: string;
  scope: string;
  conflict: boolean;
};

export type DirectoryEntry = { name: string; path: string };
export type DirectorySnapshot = {
  path: string;
  parent: string;
  directories: DirectoryEntry[];
};
export type DirectoryPick = { path: string; cancelled: boolean };

export type ChangeFile = { path: string; status?: string };
export type AskOption = { id?: string; label?: string };
export type AskQuestion = {
  id?: string;
  prompt?: string;
  allowMultiple?: boolean;
  options?: AskOption[];
};
export type ToolCard = {
  id?: string;
  type?: string;
  callId?: string;
  tool?: string;
  path?: string;
  totalLines?: number;
  startLine?: number;
  endLine?: number;
  text?: string;
  activity?: string;
  title?: string;
  questions?: AskQuestion[];
  skipped?: boolean;
  oldString?: string;
  newString?: string;
  durationMs?: number;
};

export type LogEvent = ToolCard & {
  role: string;
  text?: string;
  at?: string;
  id?: string;
  images?: { url: string; name: string }[];
};

export type LogsSnapshot = { events: LogEvent[]; activity?: string };

function asGaps(raw: unknown): Gap[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter((item) => typeof item === "string" || (item && typeof item === "object")) as Gap[];
}

function errorFromBody(status: number, body: unknown): ApiError {
  if (typeof body === "string" && body.trim()) return new ApiError(body.trim(), status);
  if (body && typeof body === "object") {
    const row = body as { error?: unknown; message?: unknown; gaps?: unknown };
    const gaps = asGaps(row.gaps);
    const msg =
      (typeof row.error === "string" && row.error.trim()) ||
      (typeof row.message === "string" && row.message.trim()) ||
      `请求失败（${status}）`;
    return new ApiError(msg, status, gaps);
  }
  return new ApiError(`请求失败（${status}）`, status);
}

async function readError(res: Response): Promise<ApiError> {
  try {
    const ct = res.headers.get("content-type") || "";
    if (ct.includes("application/json")) return errorFromBody(res.status, await res.json());
    const text = (await res.text()).trim();
    if (text) return errorFromBody(res.status, text);
  } catch {
    /* ignore */
  }
  return new ApiError(`请求失败（${res.status}）`, res.status);
}

export function isAbortError(err: unknown): boolean {
  return err instanceof Error && err.name === "AbortError";
}

async function request(url: string, init?: RequestInit): Promise<Response> {
  try {
    return await fetch(url, init);
  } catch (err) {
    if (isAbortError(err)) throw err;
    throw new Error(OFFLINE);
  }
}

export async function getState(): Promise<AppState> {
  const res = await request("/api/state");
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Partial<AppState>;
  return {
    currentLoopId: body.currentLoopId ?? null,
    loops: Array.isArray(body.loops) ? body.loops : [],
    workers: body.workers,
  };
}

export async function postJson(url: string, body: unknown): Promise<unknown> {
  const res = await request(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw await readError(res);
  const ct = res.headers.get("content-type") || "";
  if (ct.includes("application/json")) return res.json();
  return undefined;
}

export async function getDirectories(path = ""): Promise<DirectorySnapshot> {
  const query = path ? `?path=${encodeURIComponent(path)}` : "";
  const res = await request(`/api/directories${query}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Partial<DirectorySnapshot>;
  return {
    path: typeof body.path === "string" ? body.path : "",
    parent: typeof body.parent === "string" ? body.parent : "",
    directories: Array.isArray(body.directories) ? body.directories : [],
  };
}

export async function pickDirectory(path = ""): Promise<DirectoryPick> {
  const body = (await postJson("/api/directories/pick", { path })) as Partial<DirectoryPick> | undefined;
  return {
    path: typeof body?.path === "string" ? body.path : "",
    cancelled: body?.cancelled === true,
  };
}

function textFromBody(body: unknown): string {
  if (typeof body === "string") return body;
  if (body && typeof body === "object") {
    const row = body as Record<string, unknown>;
    for (const key of ["text", "content", "artifact", "body"]) {
      if (typeof row[key] === "string") return row[key];
    }
  }
  return "";
}

export async function getArtifact(name: string): Promise<string | null> {
  const res = await request(`/api/stage/artifact?name=${encodeURIComponent(name)}`);
  if (res.status === 404) return null;
  if (!res.ok) throw await readError(res);
  const ct = res.headers.get("content-type") || "";
  if (ct.includes("application/json")) return textFromBody(await res.json());
  return await res.text();
}

export type WorkspaceScope = {
  taskId?: string | null;
  cwd?: string | null;
  sessionId?: string | null;
};

export type SessionInfo = {
  workerId: string;
  pending?: string;
  kind: string;
  cwd: string;
  createdAt?: string;
  lastAt?: string;
  activity?: string;
  title?: string;
};

function asWorkspaceScope(taskIdOrScope?: string | null | WorkspaceScope): WorkspaceScope {
  if (taskIdOrScope && typeof taskIdOrScope === "object") return taskIdOrScope;
  return { taskId: taskIdOrScope || undefined };
}

function applyWorkspaceScope(q: URLSearchParams, scope?: WorkspaceScope): void {
  if (scope?.taskId) q.set("taskId", scope.taskId);
  if (scope?.cwd) q.set("cwd", scope.cwd);
  if (scope?.sessionId) q.set("sessionId", scope.sessionId);
}

function asSession(row: Record<string, unknown>): SessionInfo {
  return {
    workerId: typeof row.workerId === "string" ? row.workerId : "",
    pending: typeof row.pending === "string" ? row.pending : undefined,
    kind: typeof row.kind === "string" ? row.kind : "",
    cwd: typeof row.cwd === "string" ? row.cwd : "",
    createdAt: typeof row.createdAt === "string" ? row.createdAt : undefined,
    lastAt: typeof row.lastAt === "string" ? row.lastAt : undefined,
    activity: typeof row.activity === "string" ? row.activity : undefined,
    title: typeof row.title === "string" ? row.title : undefined,
  };
}

export async function getSessions(): Promise<{ sessions: SessionInfo[] }> {
  const res = await request("/api/sessions");
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as { sessions?: unknown };
  const sessions = Array.isArray(body.sessions)
    ? body.sessions
        .filter((item): item is Record<string, unknown> => !!item && typeof item === "object")
        .map(asSession)
    : [];
  return { sessions };
}

export async function createSession(body: {
  kind: string;
  cwd?: string;
  mode?: string;
  model?: string;
}): Promise<SessionInfo> {
  const created = await postJson("/api/sessions", body);
  if (created && typeof created === "object") {
    const row = created as Record<string, unknown>;
    const inner = row.session && typeof row.session === "object" ? (row.session as Record<string, unknown>) : row;
    return asSession(inner);
  }
  return { workerId: "", kind: body.kind, cwd: body.cwd || "" };
}

export async function setSessionCwd(workerId: string, cwd: string): Promise<SessionInfo> {
  const updated = await postJson("/api/sessions/cwd", { workerId, cwd });
  if (updated && typeof updated === "object") {
    return asSession(updated as Record<string, unknown>);
  }
  return { workerId, kind: "", cwd };
}

export async function renameSession(workerId: string, title: string): Promise<SessionInfo> {
  const renamed = await postJson("/api/sessions/rename", { workerId, title });
  if (renamed && typeof renamed === "object") {
    return asSession(renamed as Record<string, unknown>);
  }
  return { workerId, kind: "", cwd: "", title };
}

export async function deleteSession(workerId: string): Promise<void> {
  await postJson("/api/sessions/delete", { workerId });
}

export async function getWorkspaceFile(
  path: string,
  taskIdOrScope?: string | null | WorkspaceScope,
): Promise<{ text: string; truncated: boolean }> {
  const q = new URLSearchParams({ path });
  applyWorkspaceScope(q, asWorkspaceScope(taskIdOrScope));
  const res = await request(`/api/file?${q}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Record<string, unknown>;
  return { text: textFromBody(body), truncated: body.truncated === true };
}

export type WorkspaceEntry = { path: string; name?: string; dir?: boolean };

export type WorkspaceList = { cwd: string; entries: WorkspaceEntry[] };

export async function listWorkspace(dir = "", taskIdOrScope?: string | null | WorkspaceScope): Promise<WorkspaceList> {
  const q = new URLSearchParams();
  if (dir) q.set("path", dir);
  applyWorkspaceScope(q, asWorkspaceScope(taskIdOrScope));
  const res = await request(`/api/files?${q}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Record<string, unknown>;
  const raw = body.entries ?? body.files ?? [];
  const entries: WorkspaceEntry[] = [];
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (typeof item === "string") entries.push({ path: item, name: item.split("/").pop() });
      else if (item && typeof item === "object" && typeof (item as WorkspaceEntry).path === "string") {
        const row = item as WorkspaceEntry;
        entries.push({
          path: row.path,
          name: row.name || row.path.split("/").pop(),
          dir: !!row.dir || (item as { type?: string }).type === "dir",
        });
      }
    }
  }
  return { cwd: typeof body.cwd === "string" ? body.cwd : "", entries };
}

export async function searchWorkspace(
  query: string,
  taskIdOrScope?: string | null | WorkspaceScope,
): Promise<WorkspaceList> {
  const q = new URLSearchParams({ q: query });
  applyWorkspaceScope(q, asWorkspaceScope(taskIdOrScope));
  const res = await request(`/api/files/search?${q}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Record<string, unknown>;
  const raw = body.entries ?? [];
  const entries: WorkspaceEntry[] = [];
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (item && typeof item === "object" && typeof (item as WorkspaceEntry).path === "string") {
        const row = item as WorkspaceEntry;
        entries.push({
          path: row.path,
          name: row.name || row.path.split("/").pop(),
          dir: false,
        });
      }
    }
  }
  return { cwd: typeof body.cwd === "string" ? body.cwd : "", entries };
}

export async function mutateWorkspace(body: {
  op: "create" | "mkdir" | "write" | "writeb64" | "rename" | "delete" | "reveal";
  path?: string;
  to?: string;
  text?: string;
  taskId?: string | null;
  cwd?: string | null;
  sessionId?: string | null;
  workerId?: string | null;
  loopId?: string | null;
}): Promise<Record<string, unknown>> {
  const payload: Record<string, string> = { op: body.op };
  if (body.path) payload.path = body.path;
  if (body.to) payload.to = body.to;
  if (body.text != null) payload.text = body.text;
  if (body.taskId) payload.taskId = body.taskId;
  if (body.cwd) payload.cwd = body.cwd;
  if (body.sessionId) payload.sessionId = body.sessionId;
  if (body.workerId) payload.workerId = body.workerId;
  if (body.loopId) payload.loopId = body.loopId;
  const result = await postJson("/api/file", payload);
  return result && typeof result === "object" ? (result as Record<string, unknown>) : {};
}

export async function uploadInboxImage(opts: {
  path: string;
  bytes: string;
  cwd?: string | null;
  sessionId?: string | null;
  workerId?: string | null;
  loopId?: string | null;
  taskId?: string | null;
}): Promise<{ path: string; abs: string; cwd: string }> {
  const body = await mutateWorkspace({
    op: "writeb64",
    path: opts.path,
    text: opts.bytes,
    cwd: opts.cwd,
    sessionId: opts.sessionId,
    workerId: opts.workerId,
    loopId: opts.loopId,
    taskId: opts.taskId,
  });
  return {
    path: typeof body.path === "string" ? body.path : opts.path,
    abs: typeof body.abs === "string" ? body.abs : "",
    cwd: typeof body.cwd === "string" ? body.cwd : opts.cwd || "",
  };
}

export async function openInCursor(body: { taskId?: string; path?: string; line?: number }): Promise<void> {
  await postJson("/api/open", body);
}

export async function getChanges(
  taskIdOrScope: string | WorkspaceScope,
): Promise<{ files: ChangeFile[]; message?: string }> {
  const q = new URLSearchParams();
  applyWorkspaceScope(q, asWorkspaceScope(taskIdOrScope));
  const res = await request(`/api/changes?${q.toString()}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Record<string, unknown>;
  const message =
    (typeof body.message === "string" && body.message) ||
    (typeof body.error === "string" && body.error) ||
    undefined;
  const raw = body.files ?? body.changes ?? body.paths ?? [];
  const files: ChangeFile[] = [];
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (typeof item === "string") files.push({ path: item });
      else if (item && typeof item === "object" && "path" in item && typeof (item as ChangeFile).path === "string") {
        files.push({ path: (item as ChangeFile).path, status: (item as ChangeFile).status });
      }
    }
  }
  return { files, message };
}

export type ChangeDiff = { path: string; original: string; modified: string; truncated: boolean };

export async function getChangeFile(
  taskId: string,
  path: string,
  extra?: { cwd?: string | null; sessionId?: string | null },
): Promise<ChangeDiff> {
  const q = new URLSearchParams({ path });
  if (taskId) q.set("taskId", taskId);
  if (extra?.cwd) q.set("cwd", extra.cwd);
  if (extra?.sessionId) q.set("sessionId", extra.sessionId);
  const res = await request(`/api/changes?${q}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Record<string, unknown>;
  return {
    path: typeof body.path === "string" ? body.path : path,
    original: typeof body.original === "string" ? body.original : "",
    modified: typeof body.modified === "string" ? body.modified : "",
    truncated: body.truncated === true,
  };
}

export type LogsQuery = {
  loopId?: string;
  taskId?: string;
  target?: string;
  workerId?: string;
  sessionId?: string;
  replay?: boolean;
};

function logParams(query: LogsQuery): URLSearchParams {
  const params = new URLSearchParams();
  if (query.workerId) params.set("workerId", query.workerId);
  if (query.sessionId) params.set("sessionId", query.sessionId);
  if (query.loopId) params.set("loopId", query.loopId);
  if (query.taskId) params.set("taskId", query.taskId);
  else if (!query.workerId && !query.sessionId) params.set("target", query.target || "main");
  if (query.replay !== undefined) params.set("replay", String(query.replay));
  return params;
}

export async function getLogs(query: LogsQuery): Promise<LogsSnapshot> {
  const params = logParams(query);
  const res = await request(`/api/logs?${params.toString()}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as { events?: LogEvent[]; activity?: string };
  return {
    events: Array.isArray(body.events) ? body.events.filter(keepLogEvent) : [],
    activity: typeof body.activity === "string" ? body.activity : "",
  };
}

function keepLogEvent(event: LogEvent | null | undefined): event is LogEvent {
  if (!event) return false;
  if (typeof event.text === "string") return true;
  if (Array.isArray(event.questions) && event.questions.length) return true;
  if ((event.tool || "").toLowerCase().includes("askquestion")) return true;
  if (event.role === "tool") return true;
  if (event.activity) return true;
  if (event.path) return true;
  return Boolean(event.type && String(event.type).startsWith("tool"));
}

function sseRecord(data: string): Record<string, unknown> | null {
  try {
    const json = JSON.parse(data) as unknown;
    if (json && typeof json === "object") return json as Record<string, unknown>;
  } catch {
    /* ignore */
  }
  return null;
}

function sseId(data: string): string | undefined {
  const id = sseRecord(data)?.id;
  return typeof id === "string" && id ? id : undefined;
}

function parseSseBlock(block: string): { event: string; data: string } {
  let event = "message";
  const dataLines: string[] = [];
  for (const line of block.split("\n")) {
    if (line.startsWith("event:")) event = line.slice(6).trim();
    else if (line.startsWith("data:")) dataLines.push(line.slice(5).trimStart());
  }
  return { event, data: dataLines.join("\n") };
}

function sseText(data: string): string {
  if (!data || data === "[DONE]") return "";
  try {
    const json = JSON.parse(data) as Record<string, unknown> | string;
    if (typeof json === "string") return json;
    for (const key of ["delta", "token", "text", "content", "assistantText"]) {
      const value = json[key];
      if (typeof value === "string") return value;
    }
    return "";
  } catch {
    return data;
  }
}

function parseToolCard(data: string): ToolCard | null {
  try {
    const json = JSON.parse(data) as ToolCard;
    if (json && typeof json === "object") return json;
  } catch {
    /* ignore */
  }
  return null;
}

export type ChatStreamHandlers = {
  onDelta?: (text: string, id?: string) => void;
  onThinking?: (text: string, id?: string) => void;
  onTool?: (card: ToolCard) => void;
  onActivity?: (text: string) => void;
  onUser?: (text: string, id?: string) => void;
};

export type ChatSendOpts = ChatStreamHandlers & {
  mode?: string;
  model?: string;
  loopId?: string;
  workerId?: string;
  kind?: string;
  cwd?: string;
  messageId?: string;
  skillIds?: string[];
  signal?: AbortSignal;
};

function dispatchSse(event: string, data: string, handlers: ChatStreamHandlers): void {
  if (event === "error") {
    const msg = sseText(data) || data || "对话失败";
    throw new Error(msg);
  }
  if (event === "activity") {
    handlers.onActivity?.(sseText(data) || data || "");
    return;
  }
  if (event === "tool") {
    const card = parseToolCard(data);
    if (card) handlers.onTool?.(card);
    return;
  }
  if (event === "user") {
    const text = sseText(data) || data;
    if (text) handlers.onUser?.(text, sseId(data));
    return;
  }
  if (event === "thinking") {
    const text = sseText(data);
    if (text) handlers.onThinking?.(text, sseId(data));
    return;
  }
  if (event === "delta" || event === "assistant" || event === "message") {
    const text = sseText(data);
    if (text) handlers.onDelta?.(text, sseId(data));
  }
}

export async function sendChat(
  message: string,
  onChunk: (text: string) => void,
  extra?: ChatSendOpts,
): Promise<void> {
  const handlers: ChatStreamHandlers = {
    onDelta: (text, id) => {
      extra?.onDelta?.(text, id);
      onChunk(text);
    },
    onThinking: extra?.onThinking,
    onTool: extra?.onTool,
    onActivity: extra?.onActivity,
    onUser: extra?.onUser,
  };
  const payload: Record<string, string | string[]> = { message };
  if (extra?.loopId) payload.loopId = extra.loopId;
  if (extra?.workerId) payload.workerId = extra.workerId;
  if (extra?.kind) payload.kind = extra.kind;
  if (extra?.cwd) payload.cwd = extra.cwd;
  if (extra?.messageId) payload.messageId = extra.messageId;
  if (extra?.mode && extra.mode !== "agent") payload.mode = extra.mode;
  if (extra?.model) payload.model = extra.model;
  if (extra?.skillIds?.length) payload.skillIds = extra.skillIds;
  const res = await request("/api/chat/stream", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Accept: "text/event-stream, application/json",
    },
    body: JSON.stringify(payload),
    signal: extra?.signal,
  });
  if (!res.ok) throw await readError(res);
  const ct = res.headers.get("content-type") || "";
  if (ct.includes("application/json") && !ct.includes("ndjson") && !ct.includes("event-stream")) {
    const body = (await res.json()) as Record<string, unknown>;
    const text = [body.assistantText, body.text, body.notes, body.message].find(
      (v) => typeof v === "string" && v,
    ) as string | undefined;
    const id = typeof body.id === "string" ? body.id : undefined;
    if (text) {
      extra?.onDelta?.(text, id);
      onChunk(text);
    }
    return;
  }
  if (!res.body) return;
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  const sse = ct.includes("text/event-stream");
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    if (sse) {
      const parts = buf.split("\n\n");
      buf = parts.pop() ?? "";
      for (const block of parts) {
        const parsed = parseSseBlock(block);
        if (parsed.data) dispatchSse(parsed.event, parsed.data, handlers);
      }
    } else {
      onChunk(buf);
      buf = "";
    }
  }
  if (!buf) return;
  if (sse) {
    const parsed = parseSseBlock(buf);
    if (parsed.data) dispatchSse(parsed.event, parsed.data, handlers);
  } else {
    onChunk(buf);
  }
}

export type LogStreamHandlers = ChatStreamHandlers & {
  onUser?: (text: string, id?: string) => void;
  onResult?: (text: string) => void;
  onError?: (err: Error) => void;
};

export function openLogStream(query: LogsQuery, handlers: LogStreamHandlers): () => void {
  const params = logParams(query);
  const es = new EventSource(`/api/logs/stream?${params.toString()}`);
  es.addEventListener("delta", (e) => {
    const text = sseText(e.data);
    if (text) handlers.onDelta?.(text, sseId(e.data));
  });
  es.addEventListener("assistant", (e) => {
    const text = sseText(e.data);
    if (text) handlers.onDelta?.(text, sseId(e.data));
  });
  es.addEventListener("thinking", (e) => {
    const text = sseText(e.data);
    if (text) handlers.onThinking?.(text, sseId(e.data));
  });
  es.addEventListener("tool", (e) => {
    const card = parseToolCard(e.data);
    if (card) handlers.onTool?.(card);
  });
  es.addEventListener("user", (e) => {
    const text = sseText(e.data) || e.data;
    if (text) handlers.onUser?.(text, sseId(e.data));
  });
  es.addEventListener("result", (e) => {
    const text = sseText(e.data) || e.data;
    if (text) handlers.onResult?.(text);
  });
  es.addEventListener("activity", (e) => {
    handlers.onActivity?.(sseText(e.data) || e.data || "");
  });
  es.addEventListener("error", (e) => {
    if (e instanceof MessageEvent && typeof e.data === "string" && e.data) {
      handlers.onError?.(new Error(e.data));
    }
  });
  es.onerror = () => {
    es.close();
    handlers.onError?.(new Error("stream closed"));
  };
  return () => es.close();
}

export async function getAgents(): Promise<AgentsSnapshot> {
  const res = await request("/api/agents");
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as Partial<AgentsSnapshot>;
  return {
    mainAgents: Array.isArray(body.mainAgents) ? body.mainAgents : [],
    subAgents: Array.isArray(body.subAgents) ? body.subAgents : [],
  };
}

export async function getModels(): Promise<{ id: string; label: string; kind?: string }[]> {
  const res = await request("/api/models");
  if (!res.ok) return [];
  const body = (await res.json()) as { models?: { id: string; label: string; kind?: string }[] };
  return Array.isArray(body.models) ? body.models : [];
}

export async function getSkills(
  taskId?: string | null,
  loopId?: string | null,
  extra?: { cwd?: string | null; sessionId?: string | null },
): Promise<SkillInfo[]> {
  const q = new URLSearchParams();
  if (taskId) q.set("taskId", taskId);
  if (loopId) q.set("loopId", loopId);
  if (extra?.cwd) q.set("cwd", extra.cwd);
  if (extra?.sessionId) q.set("sessionId", extra.sessionId);
  const suffix = q.toString() ? `?${q.toString()}` : "";
  const res = await request(`/api/skills${suffix}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as { skills?: SkillInfo[] };
  return Array.isArray(body.skills) ? body.skills : [];
}

export async function getAgentIo(
  loopId?: string | null,
  taskId?: string | null,
): Promise<{ loopId: string; taskId: string | null; events: import("./agentIo").AgentIoEvent[] }> {
  const q = new URLSearchParams();
  if (loopId) q.set("loopId", loopId);
  if (taskId) q.set("taskId", taskId);
  const suffix = q.toString() ? `?${q.toString()}` : "";
  const res = await request(`/api/agent-io${suffix}`);
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as {
    loopId?: string;
    taskId?: string | null;
    events?: import("./agentIo").AgentIoEvent[];
  };
  return {
    loopId: typeof body.loopId === "string" ? body.loopId : "",
    taskId: body.taskId ?? null,
    events: Array.isArray(body.events) ? body.events : [],
  };
}

export function ptyUrl(query: string): string {
  const proto = location.protocol === "https:" ? "wss:" : "ws:";
  return `${proto}//${location.host}/ws/pty?${query}`;
}
