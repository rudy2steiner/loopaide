import type { Gap, Loop, StageInfo, Task } from "./api";

export const STAGES = [
  { id: "f1", fn: "F1", name: "Goal" },
  { id: "f2", fn: "F2", name: "Trigger" },
  { id: "f3", fn: "F3", name: "Design" },
  { id: "f4", fn: "F4", name: "Act" },
  { id: "f5", fn: "F5", name: "Verify" },
  { id: "f6", fn: "F6", name: "Persist" },
  { id: "f7", fn: "F7", name: "Exit" },
] as const;

const GAP_ZH: Record<string, string> = {
  missing_goal: "缺少目标（goal.md 为空）",
  missing_criteria: "缺少可判定的成功标准（spec.md）",
  unparseable_tasks: "tasks.md 无法解析",
  cyclic_graph: "任务图有环",
  missing_assignee: "执行节点缺少 assignee",
  missing_prompt: "执行节点缺少 prompt",
  no_act_work: "没有 Act 节点，也未写明无需 Act",
  invalid_citation: "引用路径不在工作区内或行号非法",
};

export function statusLabel(status?: string): string {
  switch (status) {
    case "running":
      return "运行中";
    case "blocked":
      return "阻塞";
    case "done":
      return "完成";
    case "pending":
      return "等待";
    case "stuck":
      return "卡住";
    case "failed":
      return "失败";
    default:
      return status || "未知";
  }
}

export function badgeClass(status?: string): string {
  switch (status) {
    case "running":
      return "blue";
    case "done":
      return "green";
    case "pending":
      return "purple";
    case "stuck":
    case "blocked":
      return "yellow";
    case "failed":
      return "red";
    default:
      return "";
  }
}

export function dotClass(status?: string): string {
  switch (status) {
    case "running":
      return "green";
    case "pending":
      return "blue";
    case "stuck":
    case "blocked":
      return "yellow";
    case "failed":
      return "red";
    case "done":
      return "";
    default:
      return "purple";
  }
}

export function countBy(tasks: Task[], status: string): number {
  return tasks.filter((task) => task.status === status).length;
}

export function visibleLoops(loops: Loop[]): Loop[] {
  return loops.filter((loop) => !loop.archived && loop.status !== "archived");
}

export function currentLoop(state: { loops: Loop[]; currentLoopId?: string | null }): Loop | undefined {
  return state.loops.find((loop) => loop.id === state.currentLoopId) ?? state.loops[0];
}

export function detailLoop(
  state: { loops: Loop[]; currentLoopId?: string | null },
  selectedId?: string | null,
): Loop | undefined {
  if (selectedId) {
    const selected = state.loops.find((loop) => loop.id === selectedId);
    if (selected) return selected;
  }
  return currentLoop(state);
}

export function loopRound(loop: Loop): number {
  return typeof loop.round === "number" && loop.round > 0 ? loop.round : 1;
}

function normalizeStage(raw?: string): string {
  if (!raw) return "";
  const trimmed = raw.trim().toLowerCase();
  const match = trimmed.match(/^f?([1-7])$/);
  if (match) return `f${match[1]}`;
  return trimmed;
}

export function currentStageId(loop: Loop): string {
  const fromField = normalizeStage(loop.currentStage);
  if (fromField) return fromField;
  const stages = loop.stages ?? [];
  const open = stages.find((stage) => stage.status !== "done" || stage.stale);
  const fromList = normalizeStage(open?.id);
  if (fromList) return fromList;
  return "f4";
}

export function stageMeta(id: string): { id: string; fn: string; name: string } {
  const key = normalizeStage(id) || "f4";
  return STAGES.find((stage) => stage.id === key) ?? { id: key, fn: key.toUpperCase(), name: "" };
}

export function stageName(loop: Loop): string {
  const meta = stageMeta(currentStageId(loop));
  return meta.name ? `${meta.fn} ${meta.name}` : meta.fn;
}

export function stageRoundLabel(loop: Loop): string {
  const meta = stageMeta(currentStageId(loop));
  return `${meta.fn} · round ${loopRound(loop)}`;
}

export function stageStatus(loop: Loop, id: string): StageInfo | undefined {
  const key = normalizeStage(id);
  return (loop.stages ?? []).find((stage) => normalizeStage(stage.id) === key);
}

export function isSpecMode(_loop?: Loop, _forceSpec = false): boolean {
  return false;
}

export function focusedTask(loop: Loop, focus: string): Task | undefined {
  if (!focus || focus === "main") return undefined;
  return (loop.tasks ?? []).find((task) => task.id === focus);
}

export function needsHuman(loop: Loop): boolean {
  if (loop.status === "stuck" || loop.status === "failed" || loop.status === "blocked") return true;
  if (waitingForUser(loop.activity)) return true;
  const tasks = loop.tasks ?? [];
  if (tasks.some((task) => task.status === "stuck" || task.status === "failed" || waitingForUser(task.activity))) {
    return true;
  }
  return chatQueued(loop);
}

function chatQueued(loop: Loop): boolean {
  if (typeof loop.chatQueueLength === "number" && loop.chatQueueLength > 0) return true;
  if (typeof loop.queueLength === "number" && loop.queueLength > 0) return true;
  return Array.isArray(loop.chatQueue) && loop.chatQueue.length > 0;
}

export function gapMessages(loop: Loop): string[] {
  const gaps = loop.gaps;
  if (!Array.isArray(gaps) || gaps.length === 0) return [];
  return gaps
    .map((gap: Gap) => {
      if (typeof gap === "string") return GAP_ZH[gap] || gap;
      if (gap && typeof gap === "object") {
        if (gap.message && gap.message.trim()) return gap.message;
        if (gap.code) return GAP_ZH[gap.code] || gap.code;
      }
      return "";
    })
    .filter(Boolean);
}

export function applyBlockedReason(loop: Loop): string | null {
  const gaps = gapMessages(loop);
  if (gaps.length) return gaps.join("；");
  if (loop.applyReady === true) return null;
  return "尚未齐备：成功标准或任务图仍缺（接口未返回 applyReady 时保持禁用）";
}

export function tasksForStage(loop: Loop, stageId: string): Task[] {
  const tasks = loop.tasks ?? [];
  if (!tasks.some((task) => task.stage)) return tasks;
  const key = normalizeStage(stageId);
  return tasks.filter((task) => normalizeStage(task.stage || "f4") === key);
}

export function parseTasksMd(md: string): Task[] {
  const text = md.trim();
  if (!text) return [];
  const out: Task[] = [];
  let current: Task | null = null;
  let inPrompt = false;
  const prompt: string[] = [];

  function flush() {
    if (!current) return;
    current.prompt = prompt.join("\n").replace(/\s+$/, "");
    out.push(current);
    current = null;
    inPrompt = false;
    prompt.length = 0;
  }

  for (const line of md.split("\n")) {
    if (line.startsWith("## ")) {
      flush();
      const rest = line.slice(3).trim();
      const space = rest.indexOf(" ");
      const id = (space >= 0 ? rest.slice(0, space) : rest).trim();
      const title = (space >= 0 ? rest.slice(space + 1) : "").trim();
      if (!id) continue;
      current = { id, title, stage: "f4", assignee: "", dependsOn: [], prompt: "", status: "pending" };
      continue;
    }
    if (!current) continue;
    const trimmed = line.trim();
    const field = trimmed.match(/^-?\s*(stage|assignee|dependsOn|prompt)\s*[：:]\s*(.*)$/i);
    if (field) {
      const key = field[1].toLowerCase();
      const val = field[2].trim();
      inPrompt = key === "prompt";
      if (key === "stage") current.stage = normalizeStage(val) || "f4";
      else if (key === "assignee") current.assignee = val;
      else if (key === "dependson") {
        current.dependsOn = val
          .split(/[,，\s]+/)
          .map((item) => item.trim())
          .filter(Boolean);
      } else if (key === "prompt" && val) prompt.push(val);
      continue;
    }
    if (inPrompt) prompt.push(line.startsWith("  ") ? line.slice(2) : line);
  }
  flush();
  return out;
}

export function mergeDagTasks(fromMd: Task[], fromState: Task[]): Task[] {
  if (!fromMd.length) return fromState;
  const runtime = new Map(fromState.map((task) => [task.id, task]));
  const seen = new Set<string>();
  const out: Task[] = [];
  for (const node of fromMd) {
    seen.add(node.id);
    const live = runtime.get(node.id);
    out.push(live ? { ...node, ...live, dependsOn: node.dependsOn, prompt: node.prompt || live.prompt } : node);
  }
  for (const task of fromState) {
    if (!seen.has(task.id)) out.push(task);
  }
  return out;
}

export function cyclicIds(tasks: Task[]): Set<string> {
  const ids = new Set(tasks.map((task) => task.id).filter(Boolean));
  const adj = new Map<string, string[]>();
  const indeg = new Map<string, number>();
  for (const id of ids) {
    adj.set(id, []);
    indeg.set(id, 0);
  }
  for (const task of tasks) {
    for (const dep of task.dependsOn ?? []) {
      if (!ids.has(dep) || !ids.has(task.id)) continue;
      adj.get(dep)!.push(task.id);
      indeg.set(task.id, (indeg.get(task.id) || 0) + 1);
    }
  }
  const queue = [...ids].filter((id) => (indeg.get(id) || 0) === 0);
  const seen = new Set<string>();
  while (queue.length) {
    const id = queue.shift()!;
    seen.add(id);
    for (const next of adj.get(id) || []) {
      const n = (indeg.get(next) || 0) - 1;
      indeg.set(next, n);
      if (n === 0) queue.push(next);
    }
  }
  const cyclic = new Set<string>();
  if (seen.size === ids.size) return cyclic;
  for (const id of ids) {
    if (!seen.has(id)) cyclic.add(id);
  }
  return cyclic;
}

export function nodeAlert(task: Task, all: Task[], cycle: Set<string>): boolean {
  if (cycle.has(task.id)) return true;
  const ids = new Set(all.map((item) => item.id));
  if ((task.dependsOn ?? []).some((dep) => !ids.has(dep))) return true;
  const stage = (task.stage || "f4").toLowerCase();
  if ((stage === "f4" || stage === "f5") && !(task.prompt || "").trim()) return true;
  return false;
}

export function formatGapList(gaps?: Gap[] | null): string[] {
  if (!gaps?.length) return [];
  return gapMessages({ gaps } as Loop);
}

export function taskQueueLength(task: Task): number {
  if (typeof task.queueLength === "number") return task.queueLength;
  if (Array.isArray(task.queue)) return task.queue.length;
  return 0;
}

export function liveAgentTasks(loop: Loop): Task[] {
  return (loop.tasks ?? []).filter(
    (task) =>
      task.status === "running" ||
      task.status === "stuck" ||
      task.status === "failed" ||
      waitingForUser(task.activity) ||
      taskQueueLength(task) > 0,
  );
}

export function waitingForUser(activity?: string): boolean {
  const text = activity || "";
  return text.startsWith("等待用户回答") || text.startsWith("等待用户确认");
}

export type AttentionKind = "waiting" | "failed" | "stuck" | "queued" | "blocked";

export type LoopAttention = {
  kind: AttentionKind;
  label: string;
  detail: string;
};

export function loopAttention(loop: Loop): LoopAttention | null {
  if (waitingForUser(loop.activity)) {
    return { kind: "waiting", label: "等待回答", detail: oneLine(loop.activity) };
  }
  const tasks = loop.tasks ?? [];
  const waitingTask = tasks.find((task) => waitingForUser(task.activity));
  if (waitingTask) {
    const who = waitingTask.title || waitingTask.id;
    return { kind: "waiting", label: "等待回答", detail: `${who} · ${oneLine(waitingTask.activity)}` };
  }
  const failed = tasks.filter((task) => task.status === "failed");
  if (failed.length) {
    return {
      kind: "failed",
      label: failed.length === 1 ? "任务失败" : `${failed.length} 个失败`,
      detail: taskSummaries(failed),
    };
  }
  const stuck = tasks.filter((task) => task.status === "stuck");
  if (stuck.length) {
    return {
      kind: "stuck",
      label: stuck.length === 1 ? "任务卡住" : `${stuck.length} 个卡住`,
      detail: taskSummaries(stuck),
    };
  }
  if (chatQueued(loop)) {
    return { kind: "queued", label: "对话排队", detail: "Chat 队列未空" };
  }
  if (loop.status === "stuck") {
    return { kind: "stuck", label: "卡住", detail: oneLine(loop.notes) || "循环卡住" };
  }
  if (loop.status === "failed") {
    return { kind: "failed", label: "失败", detail: oneLine(loop.notes) || "循环失败" };
  }
  if (loop.status === "blocked") {
    const gaps = gapMessages(loop);
    if (gaps.length) {
      return { kind: "blocked", label: "缺材料", detail: oneLine(gaps.join("；")) };
    }
    return { kind: "blocked", label: "阻塞", detail: oneLine(loop.notes) || "有任务失败或卡住" };
  }
  return null;
}

export function displayStatus(loop: Loop): { label: string; detail: string; badge: string } {
  const attn = loopAttention(loop);
  if (attn) {
    return { label: attn.label, detail: attn.detail, badge: attentionBadgeClass(attn.kind) };
  }
  return { label: statusLabel(loop.status), detail: "", badge: badgeClass(loop.status) };
}

export function attentionBadgeClass(kind: AttentionKind): string {
  if (kind === "failed") return "red";
  if (kind === "queued") return "purple";
  return "yellow";
}

function taskSummaries(tasks: Task[]): string {
  return tasks
    .map((task) => {
      const name = task.title || task.id;
      const extra = oneLine(task.lastEvent || task.activity);
      return extra ? `${name} · ${extra}` : name;
    })
    .join("、");
}

function oneLine(text?: string): string {
  const trimmed = (text || "").trim().replace(/\s+/g, " ");
  if (!trimmed) return "";
  return trimmed.length > 48 ? trimmed.slice(0, 48) + "…" : trimmed;
}

export type AgentStatusRow = {
  id: string;
  title: string;
  kind: string;
  activity: string;
  blocked: boolean;
};

export type SessionStatusInput = {
  id: string;
  title?: string;
  kind?: string;
  activity?: string;
  status?: string;
};

export function sessionBlocked(activity?: string, status?: string): boolean {
  return waitingForUser(activity) || status === "stuck" || status === "failed";
}

export function sessionStatusRow(session: SessionStatusInput): AgentStatusRow {
  return {
    id: session.id,
    title: session.title || session.id,
    kind: session.kind || "agent",
    activity: session.activity || "",
    blocked: sessionBlocked(session.activity, session.status),
  };
}

export function sessionStatusRows(sessions: SessionStatusInput[]): AgentStatusRow[] {
  return sessions.map(sessionStatusRow);
}

export function agentStatusRows(loop?: Loop, mainBusy = false): AgentStatusRow[] {
  if (!loop) return [];
  const live = liveAgentTasks(loop);
  const out: AgentStatusRow[] = [];
  const queued = typeof loop.chatQueueLength === "number" ? loop.chatQueueLength : 0;
  const mainWaiting = waitingForUser(loop.activity);
  if (mainBusy || queued > 0 || mainWaiting) {
    const activity = mainWaiting
      ? loop.activity || "等待用户回答"
      : loop.activity || (queued ? `队列 ${queued}` : "进行中");
    out.push({
      id: "main",
      title: "主对话",
      kind: loop.mainAgent || "main",
      activity,
      blocked: mainWaiting,
    });
  }
  for (const task of live) {
    const q = taskQueueLength(task);
    const activity = task.activity || (q ? `队列 ${q}` : "运行中");
    out.push({
      id: task.id,
      title: task.title || task.id,
      kind: task.assignee || task.kind || "agent",
      activity,
      blocked: sessionBlocked(task.activity, task.status),
    });
  }
  return out;
}

export type SuperviseTaskActions = {
  resume: boolean;
  rebind: boolean;
  stop: boolean;
  suggestedWorkerId: string;
};

export function superviseTaskActions(task: Task, loop: Loop): SuperviseTaskActions {
  const stuckOrFailed = task.status === "stuck" || task.status === "failed";
  const workerId = (task.workerId || "").trim();
  const mainId = (loop.mainWorkerId || "").trim();
  return {
    resume: stuckOrFailed && task.control !== "human",
    rebind: stuckOrFailed,
    stop: task.status === "running" || task.status === "stuck",
    suggestedWorkerId: workerId && workerId !== mainId ? workerId : "",
  };
}
