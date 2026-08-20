import type { AskQuestion, LogEvent } from "./api";

export type ChatItem = LogEvent & { startedAt?: number; finishedAt?: number };

export type QueuedMessage = { id: string; text: string; createdAt: number };

export function enqueueMessage(queue: QueuedMessage[], message: QueuedMessage): QueuedMessage[] {
  return [...queue, message];
}

export function removeQueuedMessage(queue: QueuedMessage[], id: string): QueuedMessage[] {
  return queue.filter((item) => item.id !== id);
}

export function takeQueuedMessage(queue: QueuedMessage[]): { next?: QueuedMessage; rest: QueuedMessage[] } {
  return { next: queue[0], rest: queue.slice(1) };
}

export function isAskQuestion(event: { tool?: string; questions?: unknown; activity?: string }): boolean {
  const tool = (event.tool || "").toLowerCase();
  if (tool.includes("askquestion")) return true;
  if (Array.isArray(event.questions) && event.questions.length) return true;
  return (event.activity || "").startsWith("等待用户回答") || (event.activity || "").startsWith("等待用户确认");
}

function lastAskQuestionIndex(items: ChatItem[], callId?: string): number {
  for (let i = items.length - 1; i >= 0; i -= 1) {
    if (items[i].role !== "tool" || !isAskQuestion(items[i])) continue;
    if (callId && items[i].callId) {
      if (items[i].callId === callId) return i;
      continue;
    }
    if (!items[i].skipped) return i;
  }
  return -1;
}

function mergeAskQuestion(prev: ChatItem, next: ChatItem): ChatItem {
  return {
    ...prev,
    ...next,
    questions: next.questions?.length ? next.questions : prev.questions,
    title: next.title || prev.title,
    text: next.text || prev.text,
    skipped: Boolean(next.skipped || prev.skipped),
    activity: next.activity || prev.activity,
  };
}

export function appendItem(prev: ChatItem[], next: ChatItem): ChatItem[] {
  let base =
    next.role === "assistant"
      ? prev.filter((item) => !(item.role === "assistant" && item.type === "pending"))
      : prev;
  if (next.role === "assistant") {
    let pending = -1;
    for (let i = base.length - 1; i >= 0; i -= 1) {
      if (base[i].role === "execution" && base[i].type === "pending") {
        pending = i;
        break;
      }
    }
    if (pending >= 0) {
      const parsed = next.at ? Date.parse(next.at) : Number.NaN;
      const finishedAt = Number.isFinite(parsed) ? parsed : Date.now();
      base = base.map((item, index) =>
        index === pending ? { ...item, type: "completed", finishedAt } : item,
      );
    }
  }
  if (next.role === "tool" && isAskQuestion(next)) {
    const idx = lastAskQuestionIndex(base, next.callId);
    if (idx >= 0) {
      const merged = mergeAskQuestion(base[idx], next);
      return [...base.slice(0, idx), merged, ...base.slice(idx + 1)];
    }
  }
  if (
    next.role === "assistant"
    && next.text
    && base.at(-1)?.role === "execution"
    && base.some((item) => item.role === "assistant" && item.text === next.text)
  ) {
    return base;
  }
  if (next.id) {
    let idx = -1;
    for (let i = base.length - 1; i >= 0; i -= 1) {
      if (base[i].id === next.id) {
        idx = i;
        break;
      }
    }
    if (idx >= 0) {
      if (next.role === "assistant" || next.role === "thinking") {
        const prevItem = base[idx];
        if (idx !== base.length - 1) {
          const priorText = base
            .filter((item) => item.role === next.role && item.id === next.id)
            .map((item) => item.text || "")
            .join("");
          const mergedText = mergeAssistantText(priorText, next.text);
          if (mergedText === priorText) return base;
          const text = mergedText.startsWith(priorText)
            ? mergedText.slice(priorText.length)
            : next.text;
          return text ? [...base, { ...next, text }] : base;
        }
        return [
          ...base.slice(0, idx),
          { ...prevItem, ...next, text: mergeAssistantText(prevItem.text, next.text) },
          ...base.slice(idx + 1),
        ];
      }
      if (
        next.role !== "tool"
        || !next.callId
        || (next.type || "") === (base[idx].type || "")
      ) return base;
    }
  }
  if (next.role === "tool" && next.callId) {
    const idx = base.findIndex((item) => item.role === "tool" && item.callId === next.callId);
    if (idx >= 0) {
      const prev = base[idx];
      return [
        ...base.slice(0, idx),
        {
          ...prev,
          ...next,
          oldString: next.oldString || prev.oldString,
          newString: next.newString || prev.newString,
          path: next.path || prev.path,
          text: next.text || prev.text,
          activity: next.activity || prev.activity,
          startLine: next.startLine ?? prev.startLine,
          endLine: next.endLine ?? prev.endLine,
          totalLines: next.totalLines ?? prev.totalLines,
          durationMs:
            next.durationMs ??
            (prev.durationMs ??
              (prev.at && next.at
                ? Math.max(0, Date.parse(next.at) - Date.parse(prev.at))
                : undefined)),
        },
        ...base.slice(idx + 1),
      ];
    }
  }
  if ((next.role === "assistant" || next.role === "thinking") && base.length) {
    const last = base[base.length - 1];
    if (last.role === next.role) {
      if (next.id && last.id && next.id !== last.id) {
        return [...base, next];
      }
      const text = mergeAssistantText(last.text, next.text);
      if (text === (last.text || "")) return base;
      return [...base.slice(0, -1), { ...last, ...next, text, id: next.id || last.id }];
    }
  }
  return [...base, next];
}

function mergeAssistantText(prev: string | undefined, next: string | undefined): string {
  const a = prev || "";
  const b = next || "";
  if (!b || a === b || (b && a.endsWith(b))) return a;
  if (a && b.startsWith(a)) return b;
  if (a.startsWith(b)) return a;
  return a + b;
}

export function mergeLoadedItems(current: ChatItem[], loaded: ChatItem[]): ChatItem[] {
  return current.length ? [...loaded, ...current] : loaded;
}

export function restoreExecutionRows(items: ChatItem[]): ChatItem[] {
  const restored: ChatItem[] = [];
  for (let i = 0; i < items.length; i += 1) {
    const item = items[i];
    restored.push(item);
    if (item.role !== "user" || !item.at) continue;
    const startedAt = Date.parse(item.at);
    if (!Number.isFinite(startedAt)) continue;
    const untilNextTurn = items.slice(i + 1).findIndex((candidate) => candidate.role === "user");
    const turnEnd = untilNextTurn < 0 ? items.length : i + 1 + untilNextTurn;
    if (items.slice(i + 1, turnEnd).some((candidate) => candidate.role === "execution")) continue;
    const reply = items.slice(i + 1, turnEnd).find((candidate) => candidate.role === "assistant");
    if (reply?.role !== "assistant" || !reply.at) continue;
    const finishedAt = Date.parse(reply.at);
    if (!Number.isFinite(finishedAt) || finishedAt - startedAt < 1000) continue;
    restored.push({ role: "execution", type: "completed", text: "", startedAt, finishedAt });
  }
  return restored;
}

export type AskAnswerMap = Record<string, { optionIds?: string[]; text?: string }>;

export function unansweredAskActivity(items: ChatItem[]): string {
  let waiting = "";
  for (const item of items) {
    if (item.role === "user") {
      waiting = "";
      continue;
    }
    if (item.role !== "tool" || !isAskQuestion(item)) continue;
    const prompt = (item.text || item.questions?.[0]?.prompt || "").trim();
    const fromActivity = (item.activity || "").replace(/^等待用户确认/, "等待用户回答");
    if (fromActivity.startsWith("等待用户回答")) {
      waiting = fromActivity;
    } else if (prompt) {
      waiting = "等待用户回答：" + (prompt.length > 40 ? prompt.slice(0, 40) + "…" : prompt);
    } else {
      waiting = "等待用户回答";
    }
  }
  return waiting;
}

export function questionKey(question: AskQuestion, index: number): string {
  return question.id || question.prompt || String(index);
}

export function optionKey(option: { id?: string; label?: string }, index: number): string {
  return option.id || option.label || String(index);
}

export function formatAskAnswer(questions: AskQuestion[], answers: AskAnswerMap): string | null {
  const lines: string[] = [];
  for (let i = 0; i < questions.length; i += 1) {
    const question = questions[i];
    const answer = answers[questionKey(question, i)];
    const prompt = (question.prompt || "").trim() || "刚才的提问";
    const options = question.options || [];
    if (options.length) {
      const ids = new Set(answer?.optionIds || []);
      const labels = options
        .filter((option, index) => ids.has(optionKey(option, index)))
        .map((option) => option.label || option.id || "")
        .filter(Boolean);
      if (!labels.length) return null;
      lines.push(`对提问「${prompt}」我选择：${labels.join("、")}。`);
      continue;
    }
    const text = (answer?.text || "").trim();
    if (!text) return null;
    lines.push(`对提问「${prompt}」我的回答：${text}`);
  }
  if (!lines.length) return null;
  return ["刚才的提问被自动跳过了。我的选择如下：", ...lines].join("\n");
}

export function composerAction(
  busy: boolean,
  canStop: boolean,
  text: string,
  hasImages = false,
): { kind: "send" | "stop"; disabled: boolean } {
  const ready = Boolean(text.trim() || hasImages);
  if (busy && ready) return { kind: "send", disabled: false };
  if (canStop || busy) return { kind: "stop", disabled: false };
  return { kind: "send", disabled: !ready };
}
