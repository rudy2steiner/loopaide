import {
  Children,
  forwardRef,
  useEffect,
  useImperativeHandle,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
  type RefObject,
} from "react";
import Markdown from "react-markdown";
import rehypeHighlight from "rehype-highlight";
import remarkBreaks from "remark-breaks";
import remarkGfm from "remark-gfm";
import "highlight.js/styles/github.css";
import {
  getAgentIo,
  getLogs,
  getModels,
  getSkills,
  listWorkspace,
  isAbortError,
  openLogStream,
  postJson,
  sendChat,
  uploadInboxImage,
  type AgentInfo,
  type LogEvent,
  type Loop,
  type SkillInfo,
  type Task,
  type ToolCard,
} from "./api";
import { agentLabel } from "./agentLabel";
import { loadCache, saveCache } from "./chatCache";
import { atQuery, citeTokenGlobal, filterCiteFiles, insertAtMarker, insertCiteToken, parseCite } from "./cite";
import { agentStatusRows, statusLabel, waitingForUser } from "./loopView";
import { nativeSessionId } from "./sessionId";
import { copyText } from "./copyText";
import { AgentIoPanel } from "./AgentIoPanel";
import type { AgentIoEvent } from "./agentIo";
import {
  canInvoke,
  composerKeyAction,
  filterSkills,
  insertSkillToken,
  skillHighlightParts,
  skillIdsInMessage,
  skillSourceHint,
  slashQuery,
} from "./skillPicker";
import { resolveModelId } from "./cursorModels";
import { ModelPicker } from "./ModelPicker";
import { actingLine, groupActingSteps, type ActingGroup } from "./actingLine";
import { editHunk, hunkDelta } from "./editHunk";
import {
  absInboxPath,
  appendImagePrompt,
  blobToBase64,
  inboxRelPath,
  isImageMime,
  sanitizeImageName,
  type ComposerImage,
} from "./composerImages";
import {
  appendItem,
  composerAction,
  unansweredAskActivity,
  formatAskAnswer,
  isAskQuestion,
  optionKey,
  questionKey,
  restoreExecutionRows,
  enqueueMessage,
  removeQueuedMessage,
  takeQueuedMessage,
  type QueuedMessage,
  type AskAnswerMap,
  type ChatItem,
} from "./chatItems";
import { isNearBottom, shouldFollowTranscript } from "./chatScroll";

export type { ChatItem } from "./chatItems";
export type ChatHandle = {
  insertCite: (token: string) => void;
  focusInput: () => void;
  setDraft: (text: string) => void;
};

export function chatLogQuery(opts: {
  workerId?: string;
  sessionId?: string;
  loop?: Loop;
  task?: Task;
}): { workerId?: string; sessionId?: string; loopId?: string; taskId?: string; target?: string } {
  if (!opts.loop && opts.workerId) return { workerId: opts.workerId };
  if (!opts.loop && opts.sessionId) return { sessionId: opts.sessionId };
  if (opts.task?.id) return { loopId: opts.loop?.id, taskId: opts.task.id };
  return { loopId: opts.loop?.id, target: "main" };
}

export function chatSendFields(opts: {
  workerId?: string;
  kind?: string;
  cwd?: string;
  loop?: Loop;
}): { workerId?: string; kind?: string; cwd?: string; loopId?: string } {
  if (opts.loop) return { loopId: opts.loop.id };
  const extra: { workerId?: string; kind?: string; cwd?: string } = {};
  if (opts.workerId) extra.workerId = opts.workerId;
  if (opts.kind) extra.kind = opts.kind;
  if (opts.cwd) extra.cwd = opts.cwd;
  return extra;
}

function historyEventKey(item: ChatItem): string {
  if (item.id) return `id:${item.id}`;
  return [item.role, item.type || "", item.callId || "", item.at || "", item.text || "", item.path || ""].join("|");
}

function appendHistoryTail(base: ChatItem[], snapshot: ChatItem[]): ChatItem[] {
  if (!base.length) return snapshot;
  const lastKey = historyEventKey(base[base.length - 1]);
  const anchor = snapshot.map(historyEventKey).lastIndexOf(lastKey);
  const tail = anchor >= 0 ? snapshot.slice(anchor + 1) : snapshot.filter((item) => !base.some((entry) => historyEventKey(entry) === historyEventKey(item)));
  const known = new Set(base.map(historyEventKey));
  return tail.reduce((items, item) => {
    if (known.has(historyEventKey(item))) return items;
    known.add(historyEventKey(item));
    return appendItem(items, item);
  }, [...base]);
}
type ChatMode = "agent" | "plan" | "ask";

function basename(p: string): string {
  return p.split("/").pop() || p;
}

export function formatFullDateTime(value?: string): string {
  if (!value) return "";
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return "";
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

export function formatDuration(ms?: number): string {
  if (ms == null || !Number.isFinite(ms)) return "";
  const value = Math.max(0, ms);
  if (value < 1000) return `${Math.round(value)}ms`;
  const seconds = value / 1000;
  return `${Number(seconds.toFixed(1))}s`;
}

function isQoderKind(kind?: string): boolean {
  const k = kind?.trim() || "";
  return k === "qodercli" || k === "cli-qodercli";
}

function agentLogoUrl(kind?: string): string {
  const value = (kind || "").toLowerCase();
  if (value.includes("qoder")) return "https://g.alicdn.com/qbase/qoder/0.0.65/opengraph-image.png";
  if (value.includes("cursor")) return "https://cursor.com/marketing-static/_next/image?q=70&url=%2Fmarketing-static%2Fdownload%2Fapp-icon-2d-light.png&w=3840";
  return "https://openai.com/favicon.ico";
}

function agentLogoClass(kind?: string): string {
  const value = (kind || "").toLowerCase();
  return value.includes("qoder") ? " qoder-avatar" : "";
}

function toolLabel(card: ToolCard): string {
  if (card.activity) return card.activity;
  const bits = [card.tool, card.path ? basename(card.path) : undefined].filter(Boolean);
  if (card.totalLines != null) bits.push(`${card.totalLines} 行`);
  return bits.join(" ") || card.text || "工具";
}

function asToolEvent(card: ToolCard): ChatItem {
  return { role: "tool", text: toolLabel(card), ...card };
}

function toolEventKey(event: ChatItem, index: number): string {
  return [event.id, event.callId, event.type, index].filter(Boolean).join(":") || `tool:${index}`;
}

function PaperclipIcon() {
  return (
    <svg className="acting-paperclip" viewBox="0 0 24 24" aria-hidden="true">
      <path d="M8.5 12.5 14.8 6.2a3 3 0 0 1 4.2 4.2l-8.1 8.1a5 5 0 0 1-7.1-7.1l8.5-8.5" />
    </svg>
  );
}

function CopyIcon() {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <rect x="5.5" y="5.5" width="8" height="8" rx="1.5" />
      <path d="M10.5 5.5V4A1.5 1.5 0 0 0 9 2.5H4A1.5 1.5 0 0 0 2.5 4v5A1.5 1.5 0 0 0 4 10.5h1.5" />
    </svg>
  );
}

function PencilIcon() {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <path d="M11.2 2.8a1.4 1.4 0 0 1 2 2L6.2 11.8 3 13l1.2-3.2z" />
    </svg>
  );
}

function ThumbIcon({ down = false }: { down?: boolean }) {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <g transform={down ? "rotate(180 8 8)" : undefined}>
        <path d="M6.5 7.2v7H4a1.5 1.5 0 0 1-1.5-1.5V8.7A1.5 1.5 0 0 1 4 7.2z" />
        <path d="M6.5 14.2h4.7a1.7 1.7 0 0 0 1.6-1.2l1.1-3.5a1.7 1.7 0 0 0-1.6-2.2H9.9l.6-2.4a2.2 2.2 0 0 0-1.6-2.7L6.5 7.2z" />
      </g>
    </svg>
  );
}

function ChevronIcon() {
  return (
    <svg className="execution-chevron" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M4 6.5 8 10.5 12 6.5" />
    </svg>
  );
}

function isSupervisorPayload(role: string, text: string): boolean {
  if (role === "user") return false;
  const t = text.trim();
  return t.length >= 80 && /"goal"\s*:/.test(t) && /"tasks"\s*:/.test(t);
}

export function ThoughtView({
  text,
  live,
}: {
  text: string;
  live?: boolean;
  startedAt?: number;
  finishedAt?: number;
}) {
  return (
    <div className={`cli-thought${live ? " live" : ""}`} role={live ? "status" : undefined}>
      <span className="cli-thought-mark" aria-hidden="true">●</span>
      {text ? <span className="cli-thought-text">{text}</span> : null}
    </div>
  );
}

export function Bubble({
  role,
  text,
  onOpenPath,
  onEdit,
  images,
  at,
  actingMs,
  agentStatus,
  agentKind,
  showAvatar = true,
  showMeta = true,
  continuation = false,
}: {
  role: string;
  text: string;
  onOpenPath?: (path: string, line?: number) => void;
  onEdit?: (text: string) => void;
  images?: { url: string; name: string }[];
  at?: string;
  actingMs?: number;
  agentStatus?: ReactNode;
  agentKind?: string;
  showAvatar?: boolean;
  showMeta?: boolean;
  continuation?: boolean;
}) {
  if (isSupervisorPayload(role, text)) return null;
  const user = role === "user";
  const assistant = role === "assistant";
  const [feedback, setFeedback] = useState<"up" | "down" | null>(null);
  return (
    <div className={`msg-wrap${user ? " user" : ""}${continuation ? " assistant-continuation" : ""}`}>
      {assistant && showAvatar ? (
        <div className="assistant-side">
          <div className={`assistant-avatar${agentLogoClass(agentKind)}`} aria-label="assistant">
            <img src={agentLogoUrl(agentKind)} alt="" />
          </div>
          {agentStatus}
        </div>
      ) : null}
      <div className={`msg ${role}`}>
        {user && formatFullDateTime(at) ? <div className="msg-meta user-meta">{formatFullDateTime(at)}</div> : null}
        {assistant && showMeta ? (
          <div className="msg-meta" aria-label="assistant message metadata">
            {images?.map((_, i) => <span key={i}>[Image #{i + 1}]</span>)}
            {formatFullDateTime(at) ? <span>{formatFullDateTime(at)}</span> : null}
            {formatDuration(actingMs) ? <span>耗时 {formatDuration(actingMs)}</span> : null}
          </div>
        ) : null}
        {text ? <MessageBody text={text} onOpenPath={onOpenPath} /> : null}
        {images?.length ? (
          <div className="msg-images">
            {images.map((img, i) => (
              <img key={`${img.name}-${i}`} src={img.url} alt={img.name} />
            ))}
          </div>
        ) : null}
      </div>
      {user || assistant ? (
        <div className="msg-actions">
          <button
            type="button"
            className="icon-btn"
            aria-label="复制"
            title="复制"
            onClick={() => void copyText(text)}
          >
            <CopyIcon />
          </button>
          {assistant ? (
            <>
              <button
                type="button"
                className={`icon-btn${feedback === "up" ? " selected" : ""}`}
                aria-label="赞"
                aria-pressed={feedback === "up"}
                title="有帮助"
                onClick={() => setFeedback((prev) => (prev === "up" ? null : "up"))}
              >
                <ThumbIcon />
              </button>
              <button
                type="button"
                className={`icon-btn${feedback === "down" ? " selected" : ""}`}
                aria-label="踩"
                aria-pressed={feedback === "down"}
                title="没帮助"
                onClick={() => setFeedback((prev) => (prev === "down" ? null : "down"))}
              >
                <ThumbIcon down />
              </button>
              {feedback ? (
                <span className="feedback-status" role="status" aria-live="polite">
                  {feedback === "up" ? "已标记有帮助" : "已标记无帮助"}
                </span>
              ) : null}
            </>
          ) : null}
          {user && onEdit ? (
            <button type="button" className="icon-btn" aria-label="编辑" title="编辑" onClick={() => onEdit(text)}>
              <PencilIcon />
            </button>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}

function ActingVerb({ verb }: { verb: string }) {
  const live = verb === "Editing";
  return <span className={live ? "acting-verb acting-verb-live" : "acting-verb"}>{verb}</span>;
}

function ActingCount({ value }: { value: number }) {
  const [shown, setShown] = useState(value);
  const [bump, setBump] = useState(false);
  const fromRef = useRef(value);
  useEffect(() => {
    const from = fromRef.current;
    if (from === value) return;
    const reduce = window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches;
    if (reduce) {
      fromRef.current = value;
      setShown(value);
      return;
    }
    setBump(true);
    const start = performance.now();
    const duration = Math.min(420, 90 + Math.abs(value - from) * 36);
    let raf = 0;
    const tick = (now: number) => {
      const t = Math.min(1, (now - start) / duration);
      const eased = 1 - (1 - t) * (1 - t);
      setShown(Math.round(from + (value - from) * eased));
      if (t < 1) raf = requestAnimationFrame(tick);
      else fromRef.current = value;
    };
    raf = requestAnimationFrame(tick);
    const clear = window.setTimeout(() => setBump(false), duration + 60);
    return () => {
      cancelAnimationFrame(raf);
      window.clearTimeout(clear);
    };
  }, [value]);
  return <span className={`acting-count${bump ? " bump" : ""}`}>{shown}</span>;
}

function ActingAnimatedDetail({ text }: { text: string }) {
  const parts = text.split(/(\d+)/);
  return (
    <span className="acting-detail">
      {parts.map((part, i) => (/^\d+$/.test(part) ? <ActingCount key={i} value={Number(part)} /> : part))}
    </span>
  );
}

function EditHunkView({ event }: { event: ChatItem }) {
  const hunk = editHunk(event.oldString, event.newString);
  if (!hunk) return null;
  return (
    <pre className="edit-hunk">
      {hunk.lines.map((row, i) => (
        <span key={i} className={`edit-hunk-line ${row.kind}`}>
          <span className="edit-hunk-mark">{row.kind === "add" ? "+" : row.kind === "del" ? "-" : " "}</span>
          <span className="edit-hunk-code">{row.text || " "}</span>
        </span>
      ))}
    </pre>
  );
}

export function ToolCardView({
  event,
  onOpenPath,
  onAnswer,
  durationMs,
}: {
  event: ChatItem;
  onOpenPath?: (path: string, line?: number) => void;
  onAnswer?: (text: string) => void;
  durationMs?: number;
}) {
  if (isAskQuestion(event) && (event.questions?.length || event.text)) {
    return <AskQuestionCard event={event} onAnswer={onAnswer} />;
  }
  const line = actingLine(event);
  const detail = line.detail;
  const hunk = editHunk(event.oldString, event.newString);
  const delta = hunk ? hunkDelta(hunk) : "";
  const body =
    event.path && onOpenPath ? (
      <button
        type="button"
        className="linkish"
        onClick={(ev) => {
          ev.preventDefault();
          ev.stopPropagation();
          onOpenPath(event.path!, event.startLine);
        }}
        title={event.path}
      >
        {detail || basename(event.path!)}
      </button>
    ) : detail ? (
      <span className="acting-detail">{detail}</span>
    ) : null;
  return (
    <div className="msg tool-card">
      <div className="acting-row">
        <span className="acting-icon">{line.mcp ? <PaperclipIcon /> : null}</span>
        <span className="acting-text">
          <ActingVerb verb={line.verb} />
          {body}
          {delta ? <span className="acting-delta">{delta}</span> : null}
          {formatDuration(durationMs ?? event.durationMs) ? <span className="acting-duration">{formatDuration(durationMs ?? event.durationMs)}</span> : null}
        </span>
      </div>
      <EditHunkView event={event} />
    </div>
  );
}

function ActingPathLinks({
  items,
  fallback,
  kind,
  onOpenPath,
}: {
  items: ChatItem[];
  fallback: string;
  kind: string;
  onOpenPath?: (path: string, line?: number) => void;
}) {
  const fileish = kind === "read" || kind === "write" || kind === "edit";
  const paths: string[] = [];
  const seen = new Set<string>();
  for (const item of items) {
    if (!item.path || seen.has(item.path)) continue;
    seen.add(item.path);
    paths.push(item.path);
  }
  if (!fileish || !onOpenPath || !paths.length || paths.length > 3) {
    return fallback ? <ActingAnimatedDetail text={fallback} /> : null;
  }
  return (
    <span className="acting-detail">
      {paths.map((path, i) => (
        <span key={path}>
          {i ? ", " : null}
          <button
            type="button"
            className="linkish"
            title={path}
            onClick={(ev) => {
              ev.preventDefault();
              ev.stopPropagation();
              const hit = items.find((item) => item.path === path);
              onOpenPath(path, hit?.startLine);
            }}
          >
            {basename(path)}
          </button>
        </span>
      ))}
    </span>
  );
}

function ActingGroupView({
  group,
  open,
  onOpenPath,
  onAnswer,
}: {
  group: ActingGroup<ChatItem>;
  open?: boolean;
  onOpenPath?: (path: string, line?: number) => void;
  onAnswer?: (text: string) => void;
}) {
  if (group.key === "edit" && group.items.length === 1) {
    return (
      <div className="msg tool-card edit-group">
        <div className="acting-row">
          <span className="acting-icon" />
          <span className="acting-text">
            <ActingVerb verb={group.verb} />
            <ActingPathLinks items={group.items} fallback={group.detail} kind="edit" onOpenPath={onOpenPath} />
          </span>
        </div>
        {group.items.map((event, index) => (
          <EditHunkView key={toolEventKey(event, index)} event={event} />
        ))}
      </div>
    );
  }
  const fold = group.items.length > 1;
  if (!fold) {
    return <ToolCardView event={group.items[0]} onOpenPath={onOpenPath} onAnswer={onAnswer} />;
  }
  return (
    <details className="acting-group" open={open}>
      <summary className="acting-row acting-group-summary">
        <span className="acting-icon" />
        <span className="acting-text">
          <ActingVerb verb={group.verb} />
          <ActingPathLinks items={group.items} fallback={group.detail} kind={group.key} onOpenPath={onOpenPath} />
          <ChevronIcon />
        </span>
      </summary>
      <div className="acting-group-steps">
        {group.items.map((event, index) => (
          <ToolCardView
            key={toolEventKey(event, index)}
            event={event}
            onOpenPath={onOpenPath}
            onAnswer={onAnswer}
          />
        ))}
      </div>
    </details>
  );
}

function ActingSteps({
  steps,
  liveLast,
  onOpenPath,
  onAnswer,
}: {
  steps: ChatItem[];
  liveLast?: boolean;
  onOpenPath?: (path: string, line?: number) => void;
  onAnswer?: (text: string) => void;
}) {
  const groups = groupActingSteps(steps);
  return (
    <>
      {groups.map((group, index) => (
        <ActingGroupView
          key={`${group.key}:${index}`}
          group={group}
          open={liveLast && index === groups.length - 1}
          onOpenPath={onOpenPath}
          onAnswer={onAnswer}
        />
      ))}
    </>
  );
}

function AskQuestionCard({ event, onAnswer }: { event: ChatItem; onAnswer?: (text: string) => void }) {
  const questions = event.questions?.length
    ? event.questions
    : [{ prompt: event.text || (event.activity || "").replace(/^等待用户(?:回答|确认)：?/, ""), options: [] }];
  const [answers, setAnswers] = useState<AskAnswerMap>({});
  const [sent, setSent] = useState(false);
  const payload = formatAskAnswer(questions, answers);
  const canSubmit = Boolean(onAnswer && payload && !sent);

  function toggle(questionIndex: number, optionId: string, allowMultiple?: boolean) {
    if (sent) return;
    const key = questionKey(questions[questionIndex], questionIndex);
    setAnswers((prev) => {
      const current = prev[key]?.optionIds || [];
      const optionIds = allowMultiple
        ? current.includes(optionId)
          ? current.filter((id) => id !== optionId)
          : [...current, optionId]
        : [optionId];
      return { ...prev, [key]: { ...prev[key], optionIds } };
    });
  }

  return (
    <div className={`ask-card${event.skipped ? " skipped" : ""}${sent ? " answered" : ""}`}>
      {event.title ? <div className="ask-title">{event.title}</div> : null}
      {questions.map((question, i) => {
        const key = questionKey(question, i);
        const selected = new Set(answers[key]?.optionIds || []);
        const options = question.options || [];
        return (
          <div key={key} className="ask-question">
            {question.prompt ? <div className="ask-prompt">{question.prompt}</div> : null}
            {options.length ? (
              <div className="ask-options">
                {options.map((option, j) => {
                  const optionId = optionKey(option, j);
                  const multiple = Boolean(question.allowMultiple);
                  return (
                    <label
                      key={optionId}
                      className={`ask-option${selected.has(optionId) ? " selected" : ""}`}
                    >
                      <input
                        type={multiple ? "checkbox" : "radio"}
                        name={`${event.callId || "ask"}-${key}`}
                        value={optionId}
                        checked={selected.has(optionId)}
                        disabled={sent}
                        onChange={() => toggle(i, optionId, multiple)}
                      />
                      <span className={`ask-mark${multiple ? " check" : " radio"}`} />
                      <span>{option.label}</span>
                    </label>
                  );
                })}
              </div>
            ) : (
              <textarea
                className="ask-freeform"
                rows={3}
                disabled={sent}
                value={answers[key]?.text || ""}
                placeholder="在这里写回答"
                onChange={(e) =>
                  setAnswers((prev) => ({ ...prev, [key]: { ...prev[key], text: e.target.value } }))
                }
              />
            )}
          </div>
        );
      })}
      <div className="ask-footer">
        <button
          type="button"
          className="ask-continue"
          disabled={!canSubmit}
          onClick={() => {
            if (!payload || !onAnswer || sent) return;
            setSent(true);
            onAnswer(payload);
          }}
        >
          {sent ? "已发送" : "继续"}
        </button>
      </div>
      {event.skipped && !sent ? (
        <div className="muted ask-skip-hint">
          Cursor 以脚本方式运行时会自动跳过这类提问。选好后点继续，会把你的选择作为下一句发给 agent。
        </div>
      ) : null}
    </div>
  );
}

export function ExecutionView({
  event,
  steps,
  onOpenPath,
  onAnswer,
}: {
  event: ChatItem;
  steps: ChatItem[];
  onOpenPath?: (path: string, line?: number) => void;
  onAnswer?: (text: string) => void;
}) {
  const running = event.type === "pending";
  const end = event.finishedAt ?? Date.now();
  const duration = formatDuration(end - (event.startedAt ?? end));
  const thought = running ? "执行中" : "";
  return (
    <div className="execution-row">
      <div className="execution-meta" aria-label="assistant message metadata">
        {event.startedAt != null ? <span>{formatFullDateTime(new Date(event.startedAt).toISOString())}</span> : null}
        {duration ? <span>耗时 {duration}</span> : null}
      </div>
      {thought ? (
        <div className="acting-row execution-thinking">
          <span className="acting-icon" />
          <span className="acting-text muted">{thought}</span>
        </div>
      ) : null}
      {steps.length ? (
        <ActingSteps steps={steps} liveLast={running} onOpenPath={onOpenPath} onAnswer={onAnswer} />
      ) : null}
    </div>
  );
}

export function ThinkingStatus({ startedAt }: { startedAt: number }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);
  const duration = formatDuration(now - startedAt);
  return (
    <div className="chat-thinking-status" role="status">
      <span className="chat-live-dot" />
      <span>Thinking · {duration}</span>
    </div>
  );
}

export function shouldShowPendingAssistant({
  busy,
  pendingAssistant,
  hasAssistant,
}: {
  busy: boolean;
  pendingAssistant: boolean;
  hasAssistant: boolean;
}): boolean {
  return (pendingAssistant || busy) && !hasAssistant;
}

function PendingAssistantMeta({ startedAt }: { startedAt: number }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 250);
    return () => window.clearInterval(timer);
  }, []);
  return (
    <div className="msg-meta" aria-label="assistant message metadata">
      <span>{formatFullDateTime(new Date(startedAt).toISOString())}</span>
      <span>已用时 {formatDuration(now - startedAt)}</span>
    </div>
  );
}

function TurnStatus({ startedAt, hasTools }: { startedAt: number; hasTools: boolean }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);
  const duration = formatDuration(now - startedAt);
  const label = hasTools ? "Working" : "Thinking";
  return (
    <div className="chat-turn-status" role="status">
      <span className="chat-live-dot" />
      <span>
        {label} · {duration}
      </span>
    </div>
  );
}

/** 当前轮（最后一条用户消息之后）是否已有 thinking/tool/assistant 内容。 */
export function hasTurnContent(items: ChatItem[], roles?: ChatItem["role"][]): boolean {
  let lastUser = -1;
  for (let i = items.length - 1; i >= 0; i -= 1) {
    if (items[i].role === "user") {
      lastUser = i;
      break;
    }
  }
  const includedRoles = roles ? new Set(roles) : null;
  return items
    .slice(lastUser + 1)
    .some((item) =>
      includedRoles
        ? includedRoles.has(item.role)
        : item.role === "tool" || item.role === "thinking" || item.role === "assistant",
    );
}

function isLiveThought(items: ChatItem[], item: ChatItem, busy: boolean): boolean {
  if (!busy || item.role !== "thinking") return false;
  const idx = items.lastIndexOf(item);
  if (idx < 0) return true;
  return !items.slice(idx + 1).some((next) => next.role === "assistant" || next.role === "thinking");
}

function thoughtFinishedAt(items: ChatItem[], item: ChatItem): number | undefined {
  const idx = items.indexOf(item);
  if (idx < 0) return undefined;
  const nextAssistant = items.slice(idx + 1).find((candidate) => candidate.role === "assistant");
  if (nextAssistant?.at) {
    const parsed = Date.parse(nextAssistant.at);
    if (Number.isFinite(parsed)) return parsed;
  }
  return undefined;
}

export function groupExecutionRows(items: ChatItem[]): { item: ChatItem; steps: ChatItem[]; showAvatar: boolean }[] {
  const rows: { item: ChatItem; steps: ChatItem[] }[] = [];
  for (let i = 0; i < items.length; i += 1) {
    const item = items[i];
    if (item.role === "execution") {
      const steps: ChatItem[] = [];
      while (i + 1 < items.length && items[i + 1].role === "tool" && !isAskQuestion(items[i + 1])) {
        steps.push(items[i + 1]);
        i += 1;
      }
      rows.push({ item, steps });
      continue;
    }
    if (item.role === "tool" && !isAskQuestion(item)) {
      const steps = [item];
      while (i + 1 < items.length) {
        const next = items[i + 1];
        if (next.role === "tool" && !isAskQuestion(next)) {
          steps.push(next);
          i += 1;
          continue;
        }
        // Streaming backends may insert empty assistant/thinking deltas
        // between tool events. They do not represent a visible transcript
        // row, so keep collecting the same execution group across them.
        if ((next.role === "assistant" || next.role === "thinking") && !next.text?.trim()) {
          i += 1;
          continue;
        }
        break;
      }
      rows.push({ item: { role: "acting", text: "" }, steps });
      continue;
    }
    rows.push({ item, steps: [] });
  }
  let avatarShown = false;
  return rows.map((row) => {
    if (row.item.role === "user") {
      avatarShown = false;
      return { ...row, showAvatar: false };
    }
    const agentRow = row.item.role === "execution" || row.item.role === "acting" || row.item.role === "assistant";
    const showAvatar = agentRow && !avatarShown;
    if (agentRow) avatarShown = true;
    return { ...row, showAvatar };
  });
}

function assistantActingMs(items: ChatItem[], index: number): number | undefined {
  const assistant = items[index];
  if (assistant.role !== "assistant" || !assistant.at) return undefined;
  const end = Date.parse(assistant.at);
  if (!Number.isFinite(end)) return undefined;
  for (let i = index - 1; i >= 0; i -= 1) {
    const prior = items[i];
    if (prior.role === "assistant") break;
    if (prior.role === "execution" && prior.startedAt != null) {
      return Math.max(0, end - prior.startedAt);
    }
    if (prior.role === "user" && prior.at) {
      const start = Date.parse(prior.at);
      return Number.isFinite(start) ? Math.max(0, end - start) : undefined;
    }
  }
  return undefined;
}

function citeNodes(text: string, onOpenPath?: (path: string, line?: number) => void): ReactNode {
  const parts: { t: string; cite?: ReturnType<typeof parseCite> }[] = [];
  const re = citeTokenGlobal();
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    if (m.index > last) parts.push({ t: text.slice(last, m.index) });
    parts.push({ t: m[0], cite: parseCite(m[0]) });
    last = m.index + m[0].length;
  }
  if (last < text.length) parts.push({ t: text.slice(last) });
  if (!parts.length) return text;
  return parts.map((part, i) =>
    part.cite && onOpenPath ? (
      <button
        key={i}
        type="button"
        className="linkish cite-chip"
        title={part.cite!.path}
        onClick={() => onOpenPath(part.cite!.path, part.cite!.start)}
      >
        {basename(part.cite!.path)}{part.cite!.start ? `:${part.cite!.start}` : ""}
      </button>
    ) : (
      <span key={i}>{part.t}</span>
    ),
  );
}

function withCites(children: ReactNode, onOpenPath?: (path: string, line?: number) => void): ReactNode {
  return Children.map(children, (child) => (typeof child === "string" ? citeNodes(child, onOpenPath) : child));
}

function markdownComponents(onOpenPath?: (path: string, line?: number) => void) {
  const cites = (children?: ReactNode) => withCites(children, onOpenPath);
  return {
    p: ({ children }: { children?: ReactNode }) => <p>{cites(children)}</p>,
    li: ({ children }: { children?: ReactNode }) => <li>{cites(children)}</li>,
    td: ({ children }: { children?: ReactNode }) => <td>{cites(children)}</td>,
    th: ({ children }: { children?: ReactNode }) => <th>{cites(children)}</th>,
    h1: ({ children }: { children?: ReactNode }) => <h1>{cites(children)}</h1>,
    h2: ({ children }: { children?: ReactNode }) => <h2>{cites(children)}</h2>,
    h3: ({ children }: { children?: ReactNode }) => <h3>{cites(children)}</h3>,
    h4: ({ children }: { children?: ReactNode }) => <h4>{cites(children)}</h4>,
    a: ({ href, children }: { href?: string; children?: ReactNode }) => (
      <a href={href} target="_blank" rel="noreferrer noopener">
        {cites(children)}
      </a>
    ),
  };
}

function MessageBody({
  text,
  onOpenPath,
}: {
  text: string;
  onOpenPath?: (path: string, line?: number) => void;
}) {
  return (
    <div className="md-body">
      <Markdown
        remarkPlugins={[remarkGfm, remarkBreaks]}
        rehypePlugins={[rehypeHighlight]}
        components={markdownComponents(onOpenPath)}
      >
        {text}
      </Markdown>
    </div>
  );
}


function AgentStatusList({
  loop,
  selectedId,
  onSelectMain,
  onSelectTask,
  mainBusy = false,
}: {
  loop?: Loop;
  selectedId: string;
  onSelectMain?: () => void;
  onSelectTask?: (id: string) => void;
  mainBusy?: boolean;
}) {
  const rows = useMemo(() => agentStatusRows(loop, mainBusy), [loop, mainBusy]);
  if (!rows.length) return null;
  return (
    <div className="agent-status-list" aria-label="并行 agent 状态">
      {rows.map((row) => (
        <button
          key={row.id}
          type="button"
          className={`agent-status-row${selectedId === row.id ? " active" : ""}${row.blocked ? " blocked" : ""}`}
          onClick={() => (row.id === "main" ? onSelectMain?.() : onSelectTask?.(row.id))}
        >
          <span className={`dot ${row.blocked ? "yellow" : "green"}`} />
          <b>{row.title}</b>
          <span className="muted">{row.kind}</span>
          <span className="activity-live">{row.activity}</span>
        </button>
      ))}
    </div>
  );
}

function CheckIcon() {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <path d="M3.5 8.5 6.5 11.5 12.5 4.5" />
    </svg>
  );
}

export function CopyActionView({ copied, onCopy }: { copied: boolean; onCopy: () => void }) {
  return (
    <>
      <button
        type="button"
        className={`icon-btn${copied ? " copied" : ""}`}
        aria-label={copied ? "已复制" : "复制"}
        title={copied ? "已复制" : "复制"}
        onClick={onCopy}
      >
        {copied ? <CheckIcon /> : <CopyIcon />}
      </button>
      <SessionCopiedHint visible={copied} />
    </>
  );
}

export function SessionCopiedHint({ visible }: { visible: boolean }) {
  if (!visible) return null;
  return (
    <span className="session-copied" role="status">
      已复制
    </span>
  );
}

export function SessionChip({ workerId, kind }: { workerId?: string | null; kind?: string }) {
  const native = nativeSessionId(workerId);
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(false), 1500);
    return () => window.clearTimeout(timer);
  }, [copied]);
  if (!native) {
    return (
      <div className="session-bar">
        <span className="session-chip unbound muted">尚未绑定</span>
      </div>
    );
  }
  const prefix = kind?.trim() || workerId?.slice(0, workerId.indexOf(":")) || "";
  function markCopied() {
    setCopied(true);
  }
  return (
    <div className="session-bar">
      <div className={`session-chip${copied ? " copied" : ""}`}>
        {prefix ? <span className="session-kind">{prefix} · </span> : null}
        <code className="session-id" onCopy={markCopied}>
          {native}
        </code>
        <button
          type="button"
          className="icon-btn session-copy"
          title={copied ? "已复制" : "复制 session id"}
          aria-label={copied ? "已复制" : `复制 ${native}`}
          onClick={() => {
            void copyText(native).then((ok) => {
              if (ok) markCopied();
            });
          }}
        >
          {copied ? <CheckIcon /> : <CopyIcon />}
        </button>
      </div>
      <SessionCopiedHint visible={copied} />
    </div>
  );
}

export function SkillTextHighlight({
  text,
  skills,
  highlightRef,
}: {
  text: string;
  skills: SkillInfo[];
  highlightRef?: RefObject<HTMLDivElement | null>;
}) {
  const parts = skillHighlightParts(text, skills);
  return (
    <div ref={highlightRef} className="composer-highlight" aria-hidden="true">
      {parts.map((part, i) =>
        part.skill ? (
          <span key={i} className="skill-token">
            {part.text}
          </span>
        ) : (
          <span key={i}>{part.text}</span>
        ),
      )}
    </div>
  );
}

export function SkillPicker({
  skills,
  query,
  loading,
  error,
  onPick,
}: {
  skills: SkillInfo[];
  query: string;
  loading?: boolean;
  error?: string | null;
  onPick: (skill: SkillInfo) => void;
}) {
  if (error) {
    return (
      <div className="at-picker skill-picker">
        <p className="err">{error}</p>
      </div>
    );
  }
  if (loading) {
    return (
      <div className="at-picker skill-picker">
        <p className="muted">正在加载 skills…</p>
      </div>
    );
  }
  const shown = filterSkills(skills, query);
  if (!shown.length) {
    return (
      <div className="at-picker skill-picker">
        <p className="muted">没有匹配的 skill</p>
      </div>
    );
  }
  return (
    <div className="at-picker skill-picker" role="listbox" aria-label="skills">
      {shown.map((skill) => (
        <button
          key={skill.id}
          type="button"
          disabled={!canInvoke(skill)}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => {
            if (canInvoke(skill)) onPick(skill);
          }}
        >
          <b>/{skill.name}</b>
          {skill.conflict ? <span className="err">冲突</span> : null}
          {skill.description ? <span className="skill-desc">{skill.description}</span> : null}
        </button>
      ))}
    </div>
  );
}

export function FilePicker({
  files,
  query,
  onPick,
}: {
  files: { path: string }[];
  query: string;
  onPick: (path: string) => void;
}) {
  const shown = filterCiteFiles(files, query);
  if (!files.length) {
    return (
      <div className="at-picker">
        <p className="muted">没有工作区文件。输入 @ 后选择，或直接写 path:line。</p>
      </div>
    );
  }
  if (!shown.length) {
    return (
      <div className="at-picker">
        <p className="muted">没有匹配的文件</p>
      </div>
    );
  }
  return (
    <div className="at-picker" role="listbox" aria-label="引用文件">
      {shown.map((file) => (
        <button
          key={file.path}
          type="button"
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => onPick(file.path)}
        >
          {file.path}
        </button>
      ))}
    </div>
  );
}

export function ComposerImages({
  images,
  onRemove,
}: {
  images: { id: string; name: string; previewUrl: string }[];
  onRemove: (id: string) => void;
}) {
  if (!images.length) return null;
  return (
    <div className="composer-images" aria-label="待发送图片">
      {images.map((img) => (
        <div className="composer-image" key={img.id}>
          <img src={img.previewUrl} alt={img.name} />
          <button
            type="button"
            className="composer-image-remove"
            aria-label={`移除 ${img.name}`}
            onClick={() => onRemove(img.id)}
          >
            ×
          </button>
        </div>
      ))}
    </div>
  );
}

function Composer({
  text,
  setText,
  mode,
  setMode,
  family,
  setFamily,
  effort,
  setEffort,
  apiModels,
  apiModel,
  onApiModel,
  placeholder,
  busy,
  canStop,
  onStop,
  onSubmit,
  onAttachFiles,
  images = [],
  onRemoveImage,

  inputRef,
  files,
  onPickFile,
  skills,
  skillLoading,
  skillError,
  agents,
  agentKind,
  onKind,
  workspaceSlot,
  queuedMessages,
  onCancelQueued,
  status,
}: {
  text: string;
  setText: (v: string) => void;
  mode: ChatMode;
  setMode: (v: ChatMode) => void;
  family: string;
  setFamily: (v: string) => void;
  effort: string;
  setEffort: (v: string) => void;
  apiModels?: { id: string; label: string }[];
  apiModel?: string;
  onApiModel?: (id: string) => void;
  placeholder: string;
  busy: boolean;
  canStop: boolean;
  onStop: () => void;
  onSubmit: (ev: FormEvent) => void;
  onAttachFiles: (files: File[]) => void;
  images: { id: string; name: string; previewUrl: string }[];
  onRemoveImage: (id: string) => void;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  files: { path: string }[];
  onPickFile?: (path: string) => void;
  skills: SkillInfo[];
  skillLoading: boolean;
  skillError: string | null;
  agentKind?: string;
  agents?: AgentInfo[];
  onKind?: (kind: string) => void;
  workspaceSlot?: ReactNode;
  queuedMessages: QueuedMessage[];
  onCancelQueued: (id: string) => void;
  status?: ReactNode;
}) {
  const [caret, setCaret] = useState(text.length);
  const highlightRef = useRef<HTMLDivElement>(null);
  const slash = slashQuery(text, caret);
  const at = slash === null ? atQuery(text, caret) : null;
  const hint = skillSourceHint(text, skills);
  const action = composerAction(busy, canStop, text, images.length > 0);

  function syncCaret() {
    const el = inputRef.current;
    setCaret(el ? el.selectionStart ?? text.length : text.length);
  }

  function applyEdit(next: { text: string; caret: number }) {
    setText(next.text);
    requestAnimationFrame(() => {
      const el = inputRef.current;
      el?.focus();
      el?.setSelectionRange(next.caret, next.caret);
      setCaret(next.caret);
    });
  }

  function pickSkill(skill: SkillInfo) {
    applyEdit(insertSkillToken(text, skill.name, caret));
  }

  function pickFile(path: string) {
    applyEdit(insertCiteToken(text, path, caret));
    onPickFile?.(path);
  }

  return (
    <form className="composer" onSubmit={onSubmit}>
      {status}
      {queuedMessages.length ? (
        <div className="composer-queue" aria-label="待发送消息">
          <div className="composer-queue-title">待发送 · {queuedMessages.length}</div>
          {queuedMessages.map((item, index) => (
            <div className="composer-queue-item" key={item.id}>
              <span className="composer-queue-index">{index + 1}</span>
              <span className="composer-queue-text">{item.text}</span>
              <button type="button" className="composer-queue-remove" onClick={() => onCancelQueued(item.id)} aria-label="取消排队消息">
                ×
              </button>
            </div>
          ))}
        </div>
      ) : null}
      {slash !== null ? (
        <SkillPicker
          skills={skills}
          query={slash}
          loading={skillLoading}
          error={skillError}
          onPick={pickSkill}
        />
      ) : at !== null ? (
        <FilePicker files={files} query={at} onPick={pickFile} />
      ) : null}
      {hint ? <div className="muted skill-hint">{hint}</div> : null}
      <ComposerImages images={images} onRemove={onRemoveImage} />
      <div className="composer-field">
        <SkillTextHighlight text={text} skills={skills} highlightRef={highlightRef} />
        <textarea
          ref={inputRef}
          value={text}
          placeholder={placeholder}
          rows={4}
          spellCheck={false}
          autoCorrect="off"
          autoCapitalize="off"
          onChange={(e) => {
            setText(e.target.value);
            setCaret(e.target.selectionStart ?? e.target.value.length);
          }}
          onClick={syncCaret}
          onKeyUp={syncCaret}
          onSelect={syncCaret}
          onScroll={(e) => {
            const hl = highlightRef.current;
            if (!hl) return;
            hl.scrollTop = e.currentTarget.scrollTop;
            hl.scrollLeft = e.currentTarget.scrollLeft;
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              const action = composerKeyAction(e.key, slash, at, skills, files);
              if (action.type === "skill") {
                applyEdit(insertSkillToken(text, action.name, caret));
                return;
              }
              if (action.type === "file") {
                pickFile(action.path);
                return;
              }
              if (action.type !== "submit" || (!text.trim() && !images.length)) return;
              onSubmit(e);
            }
          }}
          onPaste={(e) => {
            const items = Array.from(e.clipboardData?.items || []);
            const pasted = items
              .filter((item) => item.type.startsWith("image/"))
              .map((item) => item.getAsFile())
              .filter((file): file is File => !!file && isImageMime(file.type));
            if (!pasted.length) return;
            e.preventDefault();
            onAttachFiles(pasted);
            const clipped = e.clipboardData.getData("text/plain");
            if (clipped) {
              const next = text.slice(0, caret) + clipped + text.slice(caret);
              applyEdit({ text: next, caret: caret + clipped.length });
            }
          }}
        />
      </div>
      <div className="composer-bar">
        {workspaceSlot ? <div className="workspace-slot">{workspaceSlot}</div> : null}
        {agents?.length ? (
          <label className="composer-agent">
            <select
              aria-label="Agent"
              value={agentKind || agents[0]?.kind || ""}
              onChange={(e) => onKind?.(e.target.value)}
            >
              {agents.map((agent) => (
                <option key={agent.kind} value={agent.kind}>
                  {agentLabel(agent.kind)}
                </option>
              ))}
            </select>
          </label>
        ) : null}
        <select
          className="composer-mode-select"
          aria-label="对话模式"
          value={mode}
          onChange={(e) => setMode(e.target.value as ChatMode)}
        >
          <option value="agent">Agent</option>
          <option value="plan">Plan</option>
          <option value="ask">Ask</option>
        </select>
        {isQoderKind(agentKind) && apiModels?.length ? (
          <select
            className="composer-api-model composer-mode-select"
            aria-label="模型"
            value={apiModel || apiModels[0]?.id || ""}
            onChange={(e) => onApiModel?.(e.target.value)}
          >
            {apiModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.label}
              </option>
            ))}
          </select>
        ) : (
          <ModelPicker family={family} effort={effort} onFamily={setFamily} onEffort={setEffort} />
        )}
        <button
          type="button"
          className="icon-btn"
          title="@ 引用文件"
          onClick={() => {
            const el = inputRef.current;
            const pos = el ? el.selectionStart ?? text.length : text.length;
            applyEdit(insertAtMarker(text, pos));
          }}
        >
          @
        </button>
        <label className="icon-btn paperclip" title="粘贴或选择图片">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M8.5 12.5 14.8 6.2a3 3 0 0 1 4.2 4.2l-8.1 8.1a5 5 0 0 1-7.1-7.1l8.5-8.5" />
          </svg>
          <input
            type="file"
            accept="image/*"
            multiple
            hidden
            onChange={(e) => {
              onAttachFiles(Array.from(e.target.files || []));
              e.target.value = "";
            }}
          />
        </label>
        <div className="spacer" />
        {action.kind === "stop" ? (
          <button
            type="button"
            className="composer-action stop"
            onClick={onStop}
            title="结束当前轮，保留 workerId"
            aria-label="停止"
          >
            <span />
          </button>
        ) : (
          <button className="composer-action send" disabled={action.disabled} title="发送" aria-label="发送">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M12 4l-1.41 1.41L16.17 11H4v2h12.17l-5.58 5.59L12 20l8-8-8-8z" />
            </svg>
          </button>
        )}
      </div>
    </form>
  );
}

export const ChatPanel = forwardRef<
  ChatHandle,
  {
    loop?: Loop;
    task?: Task;
    workerId?: string;
    title?: string;
    kind?: string;
    cwd?: string;
    agents?: AgentInfo[];
    onKind?: (kind: string) => void;
    onEnsureSession?: (opts: { kind: string; cwd?: string }) => Promise<{ workerId: string; cwd?: string; kind?: string }>;
    workspaceSlot?: ReactNode;
    landing?: boolean;
    onDraftChange?: (text: string) => void;
    onNotice: (msg: string | null) => void;
    onSelectTask?: (id: string) => void;
    onSelectMain?: () => void;
    onOpenPath?: (path: string, line?: number) => void;
    onTurnDone?: () => void;
    changeFiles?: { path: string }[];
    onMarkDone?: () => void;
    onMarkFail?: () => void;
    busy?: boolean;
    onBusyChange?: (busy: boolean) => void;
    workingSince?: number | null;
    onWorkingSinceChange?: (since: number | null) => void;
  }
>(function ChatPanel(
  {
    loop,
    task,
    workerId,
    title,
    kind,
    cwd,
    agents,
    onKind,
    onEnsureSession,
    workspaceSlot,
    landing,
    onDraftChange,
    onNotice,
    onSelectTask,
    onSelectMain,
    onOpenPath,
    onTurnDone,
    changeFiles = [],
    onMarkDone,
    onMarkFail,
    busy: busyProp,
    onBusyChange,
    workingSince: workingSinceProp,
    onWorkingSinceChange,
  },
  ref,
) {
  const sessionMode = !loop;
  const isMain = !task;
  const [text, setText] = useState("");
  const [images, setImages] = useState<ComposerImage[]>([]);
  const [busyState, setBusyState] = useState(false);
  const [pendingAssistant, setPendingAssistant] = useState(false);
  const [pendingAssistantStartedAt, setPendingAssistantStartedAt] = useState<number | null>(null);
  const [workingSinceState, setWorkingSinceState] = useState<number | null>(null);
  const busyRef = useRef(false);
  const onBusyChangeRef = useRef(onBusyChange);
  onBusyChangeRef.current = onBusyChange;
  const onWorkingSinceChangeRef = useRef(onWorkingSinceChange);
  onWorkingSinceChangeRef.current = onWorkingSinceChange;
  const busy = busyProp !== undefined ? busyProp : busyState;
  const workingSince = workingSinceProp !== undefined ? workingSinceProp : workingSinceState;
  const setBusy = (value: boolean) => {
    if (onBusyChangeRef.current) onBusyChangeRef.current(value);
    else setBusyState(value);
  };
  const setWorkingSince = (value: number | null) => {
    if (onWorkingSinceChangeRef.current) onWorkingSinceChangeRef.current(value);
    else setWorkingSinceState(value);
  };
  const [activity, setActivity] = useState("");
  const [messages, setMessages] = useState<ChatItem[]>([]);
  const [queuedMessages, setQueuedMessages] = useState<QueuedMessage[]>([]);
  const [mode, setMode] = useState<ChatMode>(() => {
    try { return (window.localStorage.getItem("loopaide:chat-mode") as ChatMode) || "agent"; } catch { return "agent"; }
  });
  const [family, setFamily] = useState(() => {
    try { return window.localStorage.getItem("loopaide:model-family") || "auto"; } catch { return "auto"; }
  });
  const [effort, setEffort] = useState(() => {
    try { return window.localStorage.getItem("loopaide:model-effort") || ""; } catch { return ""; }
  });
  const [apiModels, setApiModels] = useState<{ id: string; label: string; kind?: string }[]>([]);
  const [apiModel, setApiModel] = useState("");
  const cursorModel = resolveModelId(family, effort);
  const model = isQoderKind(kind) ? apiModel : cursorModel;
  const [skills, setSkills] = useState<SkillInfo[]>([]);
  const [skillLoading, setSkillLoading] = useState(false);
  const [skillError, setSkillError] = useState<string | null>(null);
  const [ioEvents, setIoEvents] = useState<AgentIoEvent[]>([]);
  const [workspaceFiles, setWorkspaceFiles] = useState<{ path: string }[]>([]);
  const inputRef = useRef<HTMLTextAreaElement | null>(null);
  const messagesBoxRef = useRef<HTMLDivElement | null>(null);
  const followTranscriptRef = useRef(true);
  const sessionKeyRef = useRef(workerId);
  const abortRef = useRef<AbortController | null>(null);
  const suppressAbortMessageRef = useRef(false);
  const textRef = useRef(text);
  const pendingAnswerRef = useRef<string | null>(null);
  const queuedMessagesRef = useRef<QueuedMessage[]>([]);
  textRef.current = text;
  busyRef.current = busy;
  queuedMessagesRef.current = queuedMessages;

  useEffect(() => {
    onDraftChange?.(text);
  }, [text, onDraftChange]);

  useLayoutEffect(() => {
    const sessionChanged = sessionKeyRef.current !== workerId;
    if (sessionChanged) {
      sessionKeyRef.current = workerId;
      followTranscriptRef.current = true;
    }
    const el = messagesBoxRef.current;
    if (!el) return;
    if (shouldFollowTranscript({ userNearBottom: followTranscriptRef.current, sessionChanged })) {
      el.scrollTop = el.scrollHeight;
      followTranscriptRef.current = true;
    }
  }, [messages, workerId, pendingAssistant, pendingAssistantStartedAt]);

  useEffect(() => {
    try {
      window.localStorage.setItem("loopaide:chat-mode", mode);
      window.localStorage.setItem("loopaide:model-family", family);
      window.localStorage.setItem("loopaide:model-effort", effort);
    } catch {
      // Ignore unavailable local storage.
    }
  }, [mode, family, effort]);

  useEffect(() => {
    if (!isQoderKind(kind)) {
      setApiModels([]);
      setApiModel("");
      return;
    }
    let cancelled = false;
    getModels()
      .then((list) => {
        if (cancelled) return;
        const filtered = list.filter(
          (m) =>
            !m.kind ||
            m.kind === kind ||
            (isQoderKind(kind) && isQoderKind(m.kind)),
        );
        setApiModels(filtered);
        if (filtered.length && !filtered.some((m) => m.id === apiModel)) {
          setApiModel(filtered[0].id);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setApiModels([]);
          setApiModel("");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [kind]);

  useEffect(() => {
    let cancelled = false;
    setSkillLoading(true);
    setSkillError(null);
    void getSkills(task?.id, loop?.id, sessionMode ? { cwd, sessionId: nativeSessionId(workerId) || undefined } : undefined)
      .then((next) => {
        if (!cancelled) setSkills(next);
      })
      .catch((err) => {
        if (!cancelled) {
          setSkills([]);
          setSkillError(err instanceof Error ? err.message : "无法加载 skills");
        }
      })
      .finally(() => {
        if (!cancelled) setSkillLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [loop?.id, task?.id, cwd, workerId, sessionMode]);

  function loadIo() {
    if (!loop?.id) return;
    void getAgentIo(loop.id, task?.id || "main")
      .then((next) => setIoEvents(next.events))
      .catch(() => setIoEvents([]));
  }

  useEffect(() => {
    loadIo();
  }, [loop?.id, task?.id]);

  useEffect(() => {
    if (!sessionMode || !cwd) {
      setWorkspaceFiles([]);
      return;
    }
    let cancelled = false;
    void listWorkspace("", { cwd, sessionId: nativeSessionId(workerId) || undefined })
      .then((next) => {
        if (!cancelled) setWorkspaceFiles(next.entries.filter((entry) => !entry.dir).map((entry) => ({ path: entry.path })));
      })
      .catch(() => {
        if (!cancelled) setWorkspaceFiles([]);
      });
    return () => {
      cancelled = true;
    };
  }, [cwd, sessionMode]);

  useEffect(() => {
    if (!isMain) return;
    const query = chatLogQuery({ workerId, loop, task });
    if (!query.workerId && !query.sessionId && !query.loopId) {
      // A draft chat has no log identity yet. Clear the previous session's
      // local transcript so clicking "新对话" visibly opens a blank composer.
      suppressAbortMessageRef.current = true;
      abortRef.current?.abort();
      abortRef.current = null;
      setBusy(false);
      setWorkingSince(null);
      setMessages([]);
      setActivity("");
      setText("");
      setQueuedMessages([]);
      queuedMessagesRef.current = [];
      setIoEvents([]);
      return;
    }
    let cancelled = false;
    let poll: number | null = null;
    const preserveTurn = sessionMode && busyRef.current;

    // Render cached messages immediately when available. If there is no cache,
    // keep the current projection until the authoritative snapshot arrives;
    // switching sessions must not transiently erase the visible transcript.
    const cachedMessages = !preserveTurn ? loadCache(query) : null;
    if (cachedMessages) setMessages(cachedMessages);

    function applySnapshot(next: { events: LogEvent[]; activity?: string }) {
      const merged = restoreExecutionRows(
        next.events.reduce((acc, item) => appendItem(acc, item), [] as ChatItem[]),
      );
      setMessages((current) => {
        let result: ChatItem[];
        if (!preserveTurn) {
          // A cached transcript is the visible baseline. A history replay may
          // only append events after its last item; it must never rewrite or
          // reorder rows already rendered by the frontend.
          result = cachedMessages?.length
            ? appendHistoryTail(cachedMessages, merged)
            : merged;
          const pending = current.find((item) => item.role === "execution" && item.type === "pending");
          if (pending && !merged.some((item) => item.role === "execution" && item.type === "pending")) {
            result = appendItem(result, pending);
          }
        } else {
          let nextItems = merged;
          for (const item of current) {
            if (item.role === "user" && item.id && !nextItems.some((candidate) => candidate.id === item.id)) {
              nextItems = appendItem(nextItems, item);
            }
            if (item.role === "thinking" && item.text && !nextItems.some((candidate) => candidate.role === "thinking" && candidate.id === item.id && candidate.text === item.text)) {
              nextItems = appendItem(nextItems, item);
            }
          }
          const pending = current.find((item) => item.role === "execution" && item.type === "pending");
          if (pending && !nextItems.some((item) => item.role === "execution" && item.type === "pending")) {
            nextItems = appendItem(nextItems, pending);
          }
          result = nextItems;
        }
        saveCache(query, result);
        return result;
      });
      setActivity(unansweredAskActivity(merged) || next.activity || "");
    }

    function startPoll() {
      if (poll != null) return;
      async function load() {
        try {
          const next = await getLogs(query);
          if (!cancelled) applySnapshot(next);
        } catch {
          // Keep the rendered transcript during transient reload failures.
        }
      }
      void load();
      poll = window.setInterval(() => void load(), 1500);
    }

    if (sessionMode) {
      if (!preserveTurn) {
        void getLogs(query).then((next) => {
          if (!cancelled) applySnapshot(next);
        }).catch(() => {
          // Keep the rendered transcript during transient reload failures.
        });
      }

    // A session needs the same live tail after navigation as it has during the
    // initial send. Use replay=false because the snapshot/cache above is the
    // history baseline. appendItem makes duplicate SSE delivery idempotent by
    // event id and tool call id, so this is also safe while sendChat owns the
    // original stream during the same turn.
    const stop = openLogStream({ ...query, replay: false }, {
      onDelta: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => {
          const next = appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() });
          saveCache(query, next);
          return next;
        });
      },
      onThinking: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => {
          const next = appendItem(prev, { role: "thinking", text, id, at: new Date().toISOString() });
          saveCache(query, next);
          return next;
        });
      },
      onTool: (card) => {
        if (cancelled) return;
        setMessages((prev) => {
          const next = appendItem(prev, asToolEvent(card));
          saveCache(query, next);
          return next;
        });
        if (card.activity) {
          setActivity((prev) =>
            waitingForUser(prev) && !waitingForUser(card.activity) ? prev : card.activity || prev,
          );
        }
      },
      onUser: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => {
          const next = appendItem(prev, { role: "user", text, id, at: new Date().toISOString() });
          saveCache(query, next);
          return next;
        });
        setActivity((prev) => (waitingForUser(prev) ? "" : prev));
      },
      onActivity: (text) => {
        if (cancelled) return;
        setActivity((prev) => (waitingForUser(prev) && !waitingForUser(text) ? prev : text));
      },
      onError: () => {
        // EventSource reconnects itself. Keep the current transcript visible
        // rather than falling back to polling and risking a snapshot reorder.
      },
    });
      return () => {
        cancelled = true;
        stop();
        suppressAbortMessageRef.current = true;
        // Switching sessions must not abort an in-flight turn. The runner
        // continues independently and persists its events to the session log.
      };
    }

    const stop = openLogStream(query, {
      onDelta: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() }));
      },
      onThinking: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => appendItem(prev, { role: "thinking", text, id, at: new Date().toISOString() }));
      },
      onTool: (card) => {
        if (cancelled) return;
        setMessages((prev) => appendItem(prev, asToolEvent(card)));
        if (card.activity) {
          setActivity((prev) =>
            waitingForUser(prev) && !waitingForUser(card.activity) ? prev : card.activity || prev,
          );
        }
      },
      onUser: (text) => {
        if (cancelled || !text) return;
        setMessages((prev) => appendItem(prev, { role: "user", text, at: new Date().toISOString() }));
        setActivity((prev) => (waitingForUser(prev) ? "" : prev));
      },
      onActivity: (text) => {
        if (cancelled) return;
        setActivity((prev) => (waitingForUser(prev) && !waitingForUser(text) ? prev : text));
      },
      onError: () => {
        if (!cancelled) startPoll();
      },
    });
    return () => {
      cancelled = true;
      stop();
      if (poll != null) window.clearInterval(poll);
      suppressAbortMessageRef.current = true;
    };
  }, [isMain, loop?.id, workerId, task?.id, sessionMode]);

  useImperativeHandle(ref, () => ({
    insertCite(token: string) {
      const el = inputRef.current;
      const current = textRef.current;
      const caret = el ? el.selectionStart ?? current.length : current.length;
      const next = insertCiteToken(current, token, caret);
      setText(next.text);
      requestAnimationFrame(() => {
        el?.focus();
        el?.setSelectionRange(next.caret, next.caret);
      });
    },
    focusInput() {
      inputRef.current?.focus();
    },
    setDraft(next: string) {
      setText(next);
      requestAnimationFrame(() => {
        const el = inputRef.current;
        el?.focus();
        el?.setSelectionRange(next.length, next.length);
      });
    },
  }));

  function editSent(message: string) {
    setText(message);
    requestAnimationFrame(() => {
      const el = inputRef.current;
      el?.focus();
      el?.setSelectionRange(message.length, message.length);
    });
  }

  async function prepareOutgoing(
    text: string,
    attached: ComposerImage[],
    destCwd?: string,
    destWorkerId?: string,
  ): Promise<{ prompt: string; previews: { url: string; name: string }[] }> {
    if (!attached.length) return { prompt: text, previews: [] };
    if (!destCwd && !loop?.id) throw new Error("没有工作区，无法保存图片");
    const absPaths: string[] = [];
    for (const img of attached) {
      const rel = inboxRelPath(img.name, Date.now(), img.mime, img.id.replace(/-/g, "").slice(0, 6));
      const saved = await uploadInboxImage({
        path: rel,
        bytes: await blobToBase64(img.file),
        cwd: destCwd,
        sessionId: destWorkerId,
        workerId: destWorkerId,
        loopId: loop?.id,
        taskId: task?.id,
      });
      absPaths.push(saved.abs || absInboxPath(destCwd || saved.cwd, saved.path || rel));
    }
    return {
      prompt: appendImagePrompt(text, absPaths),
      previews: attached.map((img) => ({ url: img.previewUrl, name: img.name })),
    };
  }

  function attachFiles(files: File[]) {
    const next = files
      .filter((file) => isImageMime(file.type) || /\.(png|jpe?g|gif|webp)$/i.test(file.name))
      .map((file) => ({
        id: crypto.randomUUID(),
        name: sanitizeImageName(file.name || "paste.png", file.type),
        previewUrl: URL.createObjectURL(file),
        mime: file.type || "image/png",
        file,
      }));
    if (!next.length) return;
    setImages((prev) => [...prev, ...next]);
  }

  function removeImage(id: string) {
    setImages((prev) => {
      for (const img of prev) {
        if (img.id === id) URL.revokeObjectURL(img.previewUrl);
      }
      return prev.filter((img) => img.id !== id);
    });
  }

  async function sendText(message: string, opts?: { queueIfBusy?: boolean; images?: ComposerImage[] }) {
    const attached = opts?.images || [];
    let trimmed = message.trim();
    if (!trimmed && !attached.length) return;
    const restore = () => {
      setText(message);
      setImages(attached);
      setPendingAssistant(false);
      setPendingAssistantStartedAt(null);
    };
    if (isMain && busyRef.current) {
      try {
        const prepared = await prepareOutgoing(trimmed, attached, cwd, workerId);
        trimmed = prepared.prompt;
      } catch (err) {
        restore();
        onNotice(err instanceof Error ? err.message : "保存图片失败");
        return;
      }
      if (!trimmed) return;
      if (opts?.queueIfBusy || waitingForUser(activity)) {
        pendingAnswerRef.current = trimmed;
        onNotice("当前轮结束后会发送你的选择");
      } else {
        const item = { id: crypto.randomUUID(), text: trimmed, createdAt: Date.now() };
        const next = enqueueMessage(queuedMessagesRef.current, item);
        queuedMessagesRef.current = next;
        setQueuedMessages(next);
        setText("");
        onNotice(`已加入队列 · 前面还有 ${next.length - 1} 条`);
      }
      return;
    }
    onNotice(null);
    if (isMain) {
      setPendingAssistant(true);
      setPendingAssistantStartedAt(Date.now());
    }
    let activeWorkerId = workerId;
    let activeCwd = cwd;
    let previews: { url: string; name: string }[] = [];
    try {
      const prepared = await prepareOutgoing(trimmed, attached, activeCwd, activeWorkerId);
      trimmed = prepared.prompt;
      previews = prepared.previews;
    } catch (err) {
      busyRef.current = false;
      setBusy(false);
      setWorkingSince(null);
      restore();
      onNotice(err instanceof Error ? err.message : "保存图片失败");
      return;
    }
    if (!trimmed) return;
    if (isMain) {
      busyRef.current = true;
      setBusy(true);
      const startedAt = Date.now();
      setWorkingSince(startedAt);
      const messageId = crypto.randomUUID();
      setMessages((prev) => {
        const next = [
          ...prev,
          {
            role: "user" as const,
            text: trimmed,
            id: messageId,
            at: new Date(startedAt).toISOString(),
            images: previews.length ? previews : undefined,
          },
          { role: "execution" as const, type: "pending", text: "", startedAt },
        ];
        saveCache(chatLogQuery({ workerId: activeWorkerId, loop, task }), next);
        return next;
      });
      setActivity((prev) => (waitingForUser(prev) ? "" : prev));
      if (sessionMode && !activeWorkerId) {
        // The user row is committed before session creation so a new-session
        // remount cannot make the just-sent message disappear.
        try {
          const created = await onEnsureSession?.({ kind: kind || "", cwd: cwd || undefined });
          if (!created?.workerId) throw new Error("无法创建 agent 会话");
          activeWorkerId = created.workerId;
          activeCwd = created.cwd || cwd;
        } catch (err) {
          busyRef.current = false;
          setBusy(false);
          setWorkingSince(null);
          onNotice(err instanceof Error ? err.message : "创建对话失败");
          return;
        }
      }
      let gotReply = false;
      const ac = new AbortController();
      abortRef.current = ac;
      try {
        await sendChat(
          trimmed,
          () => {
            gotReply = true;
          },
          {
            mode,
            model,
            messageId,
            ...chatSendFields({ workerId: activeWorkerId, kind, cwd: activeCwd, loop }),
            skillIds: skillIdsInMessage(trimmed, skills),
            signal: ac.signal,
            onDelta: (text, id) => {
              gotReply = true;
              setPendingAssistant(false);
              setMessages((prev) => {
                const next = appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() });
                saveCache(chatLogQuery({ workerId: activeWorkerId, loop, task }), next);
                return next;
              });
            },
            onThinking: (text, id) => {
              if (!text) return;
              setMessages((prev) => {
                const next = appendItem(prev, { role: "thinking", text, id, at: new Date().toISOString() });
                saveCache(chatLogQuery({ workerId: activeWorkerId, loop, task }), next);
                return next;
              });
            },
            onTool: (card) => {
              setMessages((prev) => {
                const next = appendItem(prev, asToolEvent(card));
                saveCache(chatLogQuery({ workerId: activeWorkerId, loop, task }), next);
                return next;
              });
              if (card.activity) {
                setActivity((prev) =>
                  waitingForUser(prev) && !waitingForUser(card.activity) ? prev : card.activity || prev,
                );
              }
            },
            onActivity: (text) => {
              setActivity((prev) => (waitingForUser(prev) && !waitingForUser(text) ? prev : text));
            },
          },
        );
        if (!gotReply) {
          setMessages((prev) => {
            const lastUser = [...prev].reverse().find((item) => item.role === "user");
            const after = lastUser ? prev.slice(prev.lastIndexOf(lastUser) + 1) : prev;
            if (after.some((item) => item.role === "assistant")) return prev;
            return appendItem(prev, {
              role: "assistant",
              text: "Agent 已完成，但没有返回说明。",
              at: new Date().toISOString(),
            });
          });
        }
        onTurnDone?.();
        loadIo();
      } catch (err) {
        if (isAbortError(err)) {
          setMessages((prev) =>
            appendItem(prev, { role: "assistant", text: "已中断", at: new Date().toISOString() }),
          );
        } else {
          const msg = err instanceof Error ? err.message : "发送失败";
          onNotice(msg);
          setMessages((prev) =>
            appendItem(prev, { role: "assistant", text: msg, at: new Date().toISOString() }),
          );
        }
      } finally {
        abortRef.current = null;
        setPendingAssistant(false);
        setPendingAssistantStartedAt(null);
        setBusy(false);
        setWorkingSince(null);
        // Persist final turn messages to local cache
        setMessages((prev) => {
          const q = chatLogQuery({ workerId: activeWorkerId, loop, task });
          saveCache(q, prev);
          return prev;
        });
      }
      return;
    }
    setBusy(true);
    try {
      await postJson("/api/continue", {
        taskId: task.id,
        prompt: trimmed,
        skillIds: skillIdsInMessage(trimmed, skills),
        ...(mode !== "agent" ? { mode } : {}),
        ...(model ? { model } : {}),
      });
      loadIo();
    } catch (err) {
      onNotice(err instanceof Error ? err.message : "发送失败");
    } finally {
      setBusy(false);
    }
  }

  function submit(ev: FormEvent) {
    ev.preventDefault();
    const message = text.trim();
    const attached = images;
    if (!message && !attached.length) return;
    setText("");
    setImages([]);
    void sendText(message, { images: attached });
  }

  function sendAskAnswer(message: string) {
    void sendText(message, { queueIfBusy: true });
  }

  useEffect(() => {
    if (busy) return;
    const queued = pendingAnswerRef.current;
    if (!queued) return;
    pendingAnswerRef.current = null;
    void sendText(queued);
  }, [busy]);

  useEffect(() => {
    if (busy || pendingAnswerRef.current || !queuedMessagesRef.current.length) return;
    const { next, rest } = takeQueuedMessage(queuedMessagesRef.current);
    if (!next) return;
    queuedMessagesRef.current = rest;
    setQueuedMessages(rest);
    void sendText(next.text);
  }, [busy]);

  function cancelQueued(id: string) {
    const next = removeQueuedMessage(queuedMessagesRef.current, id);
    queuedMessagesRef.current = next;
    setQueuedMessages(next);
  }

  async function stop() {
    onNotice(null);
    abortRef.current?.abort();
    try {
      if (sessionMode) await postJson("/api/stop", { workerId });
      else if (task) await postJson("/api/stop", { taskId: task.id, loopId: loop?.id });
      else await postJson("/api/stop", { target: "main", loopId: loop?.id });
    } catch (err) {
      onNotice(err instanceof Error ? err.message : "停止失败");
    }
  }

  const taskTitle = task?.title || task?.id || "";
  const agentOptions = agents?.length ? agents : kind ? [{ kind, discovered: true } as AgentInfo] : [];
  const displayedAgentKind = sessionMode ? kind : isMain ? loop?.mainAgent : task?.assignee;
  const messageRows = useMemo(() => groupExecutionRows(messages), [messages]);
  const currentTurnHasTools = hasTurnContent(messages, ["tool"]);
  const currentTurnHasAssistant = hasTurnContent(messages, ["assistant"]);
  const askWait = unansweredAskActivity(messages);
  const statusLoop =
    loop && askWait
      ? { ...loop, activity: askWait }
      : loop &&
          waitingForUser(loop.activity) &&
          messages.some((item) => item.role === "tool" && isAskQuestion(item))
        ? { ...loop, activity: isMain && busy ? "进行中" : "" }
        : loop;
  const agentStatus = !sessionMode ? (
    <AgentStatusList
      loop={statusLoop}
      selectedId={task?.id || "main"}
      onSelectMain={onSelectMain}
      onSelectTask={onSelectTask}
      mainBusy={isMain && busy}
    />
  ) : null;

  return (
    <div className={`chat-card${isMain ? " chat-native" : ""}${landing ? " chat-card-landing" : ""}`}>
      {!landing ? (
        sessionMode ? (
          <div className="chat-head">
            {title ? <strong className="chat-title">{title}</strong> : null}
            <label>
              <select
                aria-label="Agent"
                value={kind || agentOptions[0]?.kind || ""}
                onChange={(e) => onKind?.(e.target.value)}
              >
                {agentOptions.map((agent) => (
                  <option key={agent.kind} value={agent.kind}>
                    {agentLabel(agent.kind)}
                  </option>
                ))}
              </select>
            </label>
          </div>
        ) : isMain ? (
          <div className="chat-head">
            <div>
              <b>主对话</b>
              <div className="sub">{loop?.mainAgent || "agent"}</div>
            </div>
          </div>
        ) : (
          <div className="chat-head">
            <div>
              <b>{taskTitle}</b>
              <div className="sub">{[task?.assignee || "agent", statusLabel(task?.status)].join(" · ")}</div>
            </div>
            <div className="chat-head-actions">
              {activity ? <span className="muted activity-live">{activity}</span> : null}
              <button type="button" className="btn small" onClick={onSelectMain}>
                主对话
              </button>
              {onMarkDone ? (
                <button type="button" className="btn small" onClick={onMarkDone}>
                  完成
                </button>
              ) : null}
              {onMarkFail ? (
                <button type="button" className="btn small" onClick={onMarkFail}>
                  失败
                </button>
              ) : null}
            </div>
          </div>
        )
      ) : null}
      {!landing ? (
        <SessionChip
          workerId={sessionMode ? workerId : isMain ? loop?.mainWorkerId : task?.workerId}
          kind={sessionMode ? kind : isMain ? loop?.mainAgent : task?.assignee}
        />
      ) : null}
      {sessionMode ? null : (
        <details className="agent-io-fold">
          <summary>编排 I/O</summary>
          <AgentIoPanel events={ioEvents} taskId={task?.id || "main"} />
        </details>
      )}
      {isMain ? (
        <div
          className="chat-messages"
          ref={messagesBoxRef}
          onScroll={() => {
            const el = messagesBoxRef.current;
            if (el) followTranscriptRef.current = isNearBottom(el);
          }}
        >
          {messages.length === 0 ? (
            <p className="muted chat-empty">
              {sessionMode && !cwd ? "发一句开始聊天。" : "发一句，或在左边用 ⌘L 引用文件行。"}
            </p>
          ) : null}
          {!messages.some((item) => item.role === "execution") && (shouldShowPendingAssistant({
            busy: isMain && busy,
            pendingAssistant,
            hasAssistant: currentTurnHasAssistant,
          }) || (messages.some((item) => item.role === "user") && !messages.some((item) => item.role === "assistant"))) ? (
            <div className="assistant-pending" aria-label="assistant working">
              <div className="assistant-side">
                <div className={`assistant-avatar${agentLogoClass(displayedAgentKind)}`} aria-label="assistant">
                  <img src={agentLogoUrl(displayedAgentKind)} alt="" />
                </div>
                {agentStatus}
              </div>
              {(pendingAssistantStartedAt ?? workingSince) != null ? (
                <div className="msg pending-assistant-msg">
                  <PendingAssistantMeta startedAt={(pendingAssistantStartedAt ?? workingSince)!} />
                </div>
              ) : null}
            </div>
          ) : null}
          {messageRows.map(({ item, steps, showAvatar }, i) =>
            item.role === "execution" ? (
              <div className="msg-wrap execution-wrap" key={i}>
                {showAvatar ? (
                  <div className="assistant-side">
                    <div className={`assistant-avatar${agentLogoClass(displayedAgentKind)}`} aria-label="assistant">
                      <img src={agentLogoUrl(displayedAgentKind)} alt="" />
                    </div>
                  </div>
                ) : null}
                <ExecutionView event={item} steps={steps} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
              </div>
            ) : item.role === "acting" ? (
              showAvatar ? (
                <div className="msg-wrap execution-wrap acting-avatar-wrap" key={i}>
                  <div className="assistant-side">
                    <div className={`assistant-avatar${agentLogoClass(displayedAgentKind)}`} aria-label="assistant">
                      <img src={agentLogoUrl(displayedAgentKind)} alt="" />
                    </div>
                  </div>
                  <ActingSteps steps={steps} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
                </div>
              ) : (
                <ActingSteps key={i} steps={steps} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
              )
            ) : item.role === "thinking" ? (
              <ThoughtView
                key={i}
                text={item.text || ""}
                live={isLiveThought(messages, item, busy)}
                startedAt={item.at ? Date.parse(item.at) : undefined}
                finishedAt={thoughtFinishedAt(messages, item)}
              />
            ) : item.role === "tool" ? (
              <ToolCardView key={toolEventKey(item, i)} event={item} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
            ) : (
              <Bubble
                key={i}
                role={item.role}
                text={item.text || (busy ? "…" : "")}
                images={item.images}
                at={item.at}
                actingMs={assistantActingMs(messages, messages.indexOf(item))}
                agentStatus={item.role === "assistant" ? agentStatus : undefined}
                agentKind={displayedAgentKind}
                showAvatar={showAvatar}
                showMeta={showAvatar}
                continuation={!showAvatar}
                onOpenPath={onOpenPath}
                onEdit={editSent}
              />
            ),
          )}
          {messages.length === 0 && !busy ? agentStatus : null}
          {busy && workingSince != null ? <TurnStatus startedAt={workingSince} hasTools={currentTurnHasTools} /> : null}
        </div>
      ) : (
        <AgentLog
          loopId={loop?.id}
          taskId={task.id}
          onOpenPath={onOpenPath}
          onEdit={editSent}
          onAnswer={sendAskAnswer}
        />
      )}
      <Composer
        text={text}
        setText={setText}
        mode={mode}
        setMode={setMode}
        family={family}
        setFamily={setFamily}
        effort={effort}
        setEffort={setEffort}
        apiModels={apiModels}
        apiModel={apiModel}
        onApiModel={setApiModel}
        placeholder={
          sessionMode
            ? cwd
              ? "发一句，输入 @ 引用文件，或 ⌘L 引用左边的行…"
              : "发一句开始聊天…"
            : isMain
              ? "问循环，输入 @ 引用文件，或 ⌘L 引用左边的行…"
              : "给这个 agent 发一句…"
        }
        busy={isMain && busy}
        canStop={isMain ? busy : !!task && (task.status === "running" || task.status === "stuck")}
        onStop={() => void stop()}
        onSubmit={submit}
        onAttachFiles={attachFiles}
        images={images}
        onRemoveImage={removeImage}
        inputRef={inputRef}
        files={sessionMode ? workspaceFiles : changeFiles}
        onPickFile={(p) => onOpenPath?.(p)}
        skills={skills}
        skillLoading={skillLoading}
        skillError={skillError}
        agents={agentOptions}
        agentKind={kind}
        onKind={onKind}
        workspaceSlot={workspaceSlot}
        queuedMessages={queuedMessages}
        onCancelQueued={cancelQueued}
      />
    </div>
  );
});

export function AgentLog({
  loopId,
  taskId,
  target,
  onOpenPath,
  onEdit,
  onAnswer,
}: {
  loopId?: string;
  taskId?: string;
  target?: string;
  onOpenPath?: (path: string, line?: number) => void;
  onEdit?: (text: string) => void;
  onAnswer?: (text: string) => void;
}) {
  const [events, setEvents] = useState<LogEvent[]>([]);
  const [activity, setActivity] = useState("");
  const bottom = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    let cancelled = false;
    let poll: number | null = null;
    const query = { loopId, ...(taskId ? { taskId } : { target: target || "main" }) };

    function startPoll() {
      if (poll != null) return;
      async function load() {
        try {
          const next = await getLogs(query);
          if (!cancelled) {
            setEvents(next.events.reduce((acc, item) => appendItem(acc, item), [] as ChatItem[]));
            setActivity(next.activity || "");
          }
        } catch {
          if (!cancelled) setEvents([]);
        }
      }
      void load();
      poll = window.setInterval(() => void load(), 1500);
    }

    const stop = openLogStream(query, {
      onDelta: (text) => setEvents((prev) => appendItem(prev, { role: "assistant", text })),
      onThinking: (text, id) => setEvents((prev) => appendItem(prev, { role: "thinking", text, id })),
      onTool: (card) => {
        setEvents((prev) => appendItem(prev, asToolEvent(card)));
        if (card.activity) {
          setActivity((prev) =>
            waitingForUser(prev) && !waitingForUser(card.activity) ? prev : card.activity || prev,
          );
        }
      },
      onUser: (text) => {
        setEvents((prev) => [...prev, { role: "user", text }]);
        setActivity((prev) => (waitingForUser(prev) ? "" : prev));
      },
      onResult: (text) => setEvents((prev) => [...prev, { role: "result", text }]),
      onActivity: (text) => {
        setActivity((prev) => (waitingForUser(prev) && !waitingForUser(text) ? prev : text));
      },
      onError: () => {
        if (!cancelled) startPoll();
      },
    });

    return () => {
      cancelled = true;
      stop();
      if (poll != null) window.clearInterval(poll);
    };
  }, [loopId, taskId, target]);

  useEffect(() => {
    const box = bottom.current?.parentElement;
    if (box) box.scrollTop = box.scrollHeight;
  }, [events]);

  return (
    <div className="chat-messages">
      {activity ? (
        <div className="acting-row activity-live">
          <span className="acting-icon" />
          <span className="acting-text muted">{activity}</span>
        </div>
      ) : null}
      {events.length === 0 ? <p className="muted chat-empty">还没有输出。跑起来后工具和回复会出现在这里。</p> : null}
      {groupExecutionRows(events).map(({ item, steps }, i) =>
        item.role === "execution" ? (
          <ExecutionView key={i} event={item} steps={steps} onOpenPath={onOpenPath} onAnswer={onAnswer} />
        ) : item.role === "acting" ? (
          <ActingSteps key={i} steps={steps} onOpenPath={onOpenPath} onAnswer={onAnswer} />
        ) : item.role === "thinking" ? (
          <ThoughtView
            key={i}
            text={item.text || ""}
            startedAt={item.at ? Date.parse(item.at) : undefined}
            finishedAt={thoughtFinishedAt(events, item)}
          />
        ) : item.role === "tool" ? (
          <ToolCardView key={toolEventKey(item, i)} event={item} onOpenPath={onOpenPath} onAnswer={onAnswer} />
        ) : (
          <Bubble
            key={i}
            role={item.role === "user" ? "user" : "assistant"}
                text={item.text || ""}
                images={item.images}
                at={item.at}
                actingMs={assistantActingMs(events, events.indexOf(item))}
                onOpenPath={onOpenPath}
            onEdit={onEdit}
          />
        ),
      )}
      <div ref={bottom} />
    </div>
  );
}

export function TaskSession({
  task,
  loop,
  onNotice,
  onSelectTask,
  onSelectMain,
  onOpenPath,
  changeFiles,
}: {
  task?: Task;
  loop?: Loop;
  onNotice: (msg: string | null) => void;
  onSelectTask?: (id: string) => void;
  onSelectMain?: () => void;
  onOpenPath?: (path: string, line?: number) => void;
  changeFiles?: { path: string }[];
}) {
  if (!task) return <p className="muted">请选择一个任务。</p>;
  return (
    <ChatPanel
      loop={loop}
      task={task}
      onNotice={onNotice}
      onSelectTask={onSelectTask}
      onSelectMain={onSelectMain}
      onOpenPath={onOpenPath}
      changeFiles={changeFiles}
    />
  );
}
