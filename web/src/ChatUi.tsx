import {
  Children,
  forwardRef,
  useEffect,
  useImperativeHandle,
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

export type { ChatItem } from "./chatItems";
export type ChatHandle = {
  insertCite: (token: string) => void;
  focusInput: () => void;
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
type ChatMode = "agent" | "plan" | "ask";

function basename(p: string): string {
  return p.split("/").pop() || p;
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

export function Bubble({
  role,
  text,
  onOpenPath,
  onEdit,
  images,
}: {
  role: string;
  text: string;
  onOpenPath?: (path: string, line?: number) => void;
  onEdit?: (text: string) => void;
  images?: { url: string; name: string }[];
}) {
  if (isSupervisorPayload(role, text)) return null;
  const user = role === "user";
  const assistant = role === "assistant";
  const [feedback, setFeedback] = useState<"up" | "down" | null>(null);
  return (
    <div className={`msg-wrap${user ? " user" : ""}`}>
      <div className={`msg ${role}`}>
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

export function ToolCardView({
  event,
  onOpenPath,
  onAnswer,
}: {
  event: ChatItem;
  onOpenPath?: (path: string, line?: number) => void;
  onAnswer?: (text: string) => void;
}) {
  if (isAskQuestion(event) && (event.questions?.length || event.text)) {
    return <AskQuestionCard event={event} onAnswer={onAnswer} />;
  }
  const line = actingLine(event);
  const detail = line.detail;
  const body =
    event.path && onOpenPath ? (
      <button type="button" className="linkish" onClick={() => onOpenPath(event.path!)} title={event.path}>
        {detail || basename(event.path!)}
      </button>
    ) : detail ? (
      <span className="acting-detail">{detail}</span>
    ) : null;
  return (
    <div className="msg tool-card acting-row">
      <span className="acting-icon">{line.mcp ? <PaperclipIcon /> : null}</span>
      <span className="acting-text">
        <span className="acting-verb">{line.verb}</span>
        {body}
      </span>
    </div>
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
  if (group.items.length === 1) {
    return <ToolCardView event={group.items[0]} onOpenPath={onOpenPath} onAnswer={onAnswer} />;
  }
  return (
    <details className="acting-group" open={open}>
      <summary className="acting-row acting-group-summary">
        <span className="acting-icon" />
        <span className="acting-text">
          <span className="acting-verb">{group.verb}</span>
          {group.detail ? <span className="acting-detail">{group.detail}</span> : null}
        </span>
        <ChevronIcon />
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
  const [now, setNow] = useState(() => Date.now());
  const [open, setOpen] = useState(running);
  useEffect(() => {
    if (!running) {
      setOpen(false);
      return;
    }
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [running]);
  const end = event.finishedAt ?? now;
  const seconds = Math.max(0, Math.floor((end - (event.startedAt ?? end)) / 1000));
  return (
    <details className="execution-row" open={open} onToggle={(ev) => setOpen(ev.currentTarget.open)}>
      <summary className="execution-summary">
        <span>Worked for {seconds}s</span>
        <ChevronIcon />
      </summary>
      {steps.length || running ? (
        <div className="execution-steps">
          {steps.length ? (
            <ActingSteps steps={steps} liveLast={running} onOpenPath={onOpenPath} onAnswer={onAnswer} />
          ) : (
            <div className="acting-row execution-thinking">
              <span className="acting-icon" />
              <span className="acting-text muted">Thinking…</span>
            </div>
          )}
        </div>
      ) : null}
    </details>
  );
}

function groupExecutionRows(items: ChatItem[]): { item: ChatItem; steps: ChatItem[] }[] {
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
      while (i + 1 < items.length && items[i + 1].role === "tool" && !isAskQuestion(items[i + 1])) {
        steps.push(items[i + 1]);
        i += 1;
      }
      rows.push({ item: { role: "acting", text: "" }, steps });
      continue;
    }
    rows.push({ item, steps: [] });
  }
  return rows;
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

function CopyActionButton({ text }: { text: string }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(false), 1500);
    return () => window.clearTimeout(timer);
  }, [copied]);
  return (
    <CopyActionView
      copied={copied}
      onCopy={() => {
        void copyText(text).then((ok) => {
          if (ok) setCopied(true);
        });
      }}
    />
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
}: {
  text: string;
  setText: (v: string) => void;
  mode: ChatMode;
  setMode: (v: ChatMode) => void;
  family: string;
  setFamily: (v: string) => void;
  effort: string;
  setEffort: (v: string) => void;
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
                  {agent.kind}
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
        <ModelPicker family={family} effort={effort} onFamily={setFamily} onEffort={setEffort} />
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
            ↑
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
    onNotice: (msg: string | null) => void;
    onSelectTask?: (id: string) => void;
    onSelectMain?: () => void;
    onOpenPath?: (path: string, line?: number) => void;
    onTurnDone?: () => void;
    changeFiles?: { path: string }[];
    onMarkDone?: () => void;
    onMarkFail?: () => void;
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
    onNotice,
    onSelectTask,
    onSelectMain,
    onOpenPath,
    onTurnDone,
    changeFiles = [],
    onMarkDone,
    onMarkFail,
  },
  ref,
) {
  const sessionMode = !loop;
  const isMain = !task;
  const [text, setText] = useState("");
  const [images, setImages] = useState<ComposerImage[]>([]);
  const [busy, setBusy] = useState(false);
  const [workingSince, setWorkingSince] = useState<number | null>(null);
  const [activity, setActivity] = useState("");
  const [messages, setMessages] = useState<ChatItem[]>([]);
  const [queuedMessages, setQueuedMessages] = useState<QueuedMessage[]>([]);
  const [mode, setMode] = useState<ChatMode>("agent");
  const [family, setFamily] = useState("auto");
  const [effort, setEffort] = useState("");
  const model = resolveModelId(family, effort);
  const [skills, setSkills] = useState<SkillInfo[]>([]);
  const [skillLoading, setSkillLoading] = useState(false);
  const [skillError, setSkillError] = useState<string | null>(null);
  const [ioEvents, setIoEvents] = useState<AgentIoEvent[]>([]);
  const [workspaceFiles, setWorkspaceFiles] = useState<{ path: string }[]>([]);
  const inputRef = useRef<HTMLTextAreaElement | null>(null);
  const abortRef = useRef<AbortController | null>(null);
  const textRef = useRef(text);
  const busyRef = useRef(false);
  const pendingAnswerRef = useRef<string | null>(null);
  const queuedMessagesRef = useRef<QueuedMessage[]>([]);
  textRef.current = text;
  busyRef.current = busy;
  queuedMessagesRef.current = queuedMessages;

  useEffect(() => {
    setMode("agent");
  }, [isMain, task?.id]);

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
      // local transcript so clicking “新对话” visibly opens a blank composer.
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
    if (!preserveTurn) setMessages([]);

    function applySnapshot(next: { events: LogEvent[]; activity?: string }) {
      const merged = restoreExecutionRows(
        next.events.reduce((acc, item) => appendItem(acc, item), [] as ChatItem[]),
      );
      setMessages((current) => {
        if (!preserveTurn) return merged;
        // The first message can be sent while the newly-created session is
        // still attaching its log subscription. Keep the local user/pending
        // row until the replay catches up, otherwise “Thinking…” disappears.
        let nextItems = merged;
        for (const item of current) {
          if (item.role === "user" && item.id && !nextItems.some((candidate) => candidate.id === item.id)) {
            nextItems = appendItem(nextItems, item);
          }
        }
        const pending = current.find((item) => item.role === "execution" && item.type === "pending");
        if (pending && !nextItems.some((item) => item.role === "execution" && item.type === "pending")) {
          nextItems = appendItem(nextItems, pending);
        }
        return nextItems;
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
          if (!cancelled) setMessages([]);
        }
      }
      void load();
      poll = window.setInterval(() => void load(), 1500);
    }

    if (sessionMode) {
      let stopLive: (() => void) | null = null;
      void getLogs(query).then((next) => {
        if (cancelled) return;
        applySnapshot(next);
        // History is loaded above; subscribe only to new events so refresh recovery
        // never replays the same transcript into the live message list.
        // Replay the small hand-off window between the snapshot and the
        // EventSource connection; appendItem de-duplicates replayed events.
        stopLive = openLogStream(query, {
          onDelta: (text, id) => {
            if (cancelled || !text) return;
            setMessages((prev) => appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() }));
          },
          onTool: (card) => {
            if (cancelled) return;
            setMessages((prev) => appendItem(prev, asToolEvent(card)));
            if (card.activity) setActivity((prev) => card.activity || prev);
          },
          // The composer inserts the current user message locally; the snapshot
          // restores older user messages, so a live user event would be redundant.
          onUser: () => {},
          onActivity: (text) => {
            if (!cancelled) setActivity(text);
          },
        });
      }).catch(() => {
        if (!cancelled) setMessages([]);
      });
      return () => {
        cancelled = true;
        stopLive?.();
      };
    }

    const stop = openLogStream(query, {
      onDelta: (text, id) => {
        if (cancelled || !text) return;
        setMessages((prev) => appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() }));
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
    let activeWorkerId = workerId;
    let activeCwd = cwd;
    if (sessionMode && isMain && !activeWorkerId) {
      // Mark the turn as active before creating the session. React may commit
      // the new workerId before the async creation promise resumes.
      busyRef.current = true;
      setBusy(true);
      setWorkingSince(Date.now());
      try {
        const created = await onEnsureSession?.({ kind: kind || "", cwd: cwd || undefined });
        if (!created?.workerId) {
          busyRef.current = false;
          setBusy(false);
          setWorkingSince(null);
          restore();
          onNotice("无法创建 agent 会话");
          return;
        }
        activeWorkerId = created.workerId;
        activeCwd = created.cwd || cwd;
      } catch (err) {
        busyRef.current = false;
        setBusy(false);
        setWorkingSince(null);
        restore();
        onNotice(err instanceof Error ? err.message : "创建对话失败");
        return;
      }
    }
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
      setBusy(true);
      const startedAt = Date.now();
      setWorkingSince(startedAt);
      const messageId = crypto.randomUUID();
      setMessages((prev) => [
        ...prev,
        {
          role: "user",
          text: trimmed,
          id: messageId,
          at: new Date(startedAt).toISOString(),
          images: previews.length ? previews : undefined,
        },
        { role: "execution", type: "pending", text: "", startedAt },
      ]);
      setActivity((prev) => (waitingForUser(prev) ? "" : prev));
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
              if (sessionMode) return;
              gotReply = true;
              setMessages((prev) =>
                appendItem(prev, { role: "assistant", text, id, at: new Date().toISOString() }),
              );
            },
            onTool: (card) => {
              if (sessionMode) return;
              setMessages((prev) => appendItem(prev, asToolEvent(card)));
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
        setBusy(false);
        setWorkingSince(null);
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
  const messageRows = useMemo(() => groupExecutionRows(messages), [messages]);
  const hasExecutionRow = messages.some((item) => item.role === "execution");
  const askWait = unansweredAskActivity(messages);
  const statusLoop =
    loop && askWait
      ? { ...loop, activity: askWait }
      : loop &&
          waitingForUser(loop.activity) &&
          messages.some((item) => item.role === "tool" && isAskQuestion(item))
        ? { ...loop, activity: isMain && busy ? "进行中" : "" }
        : loop;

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
                    {agent.kind}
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
      {sessionMode ? null : (
        <AgentStatusList
          loop={statusLoop}
          selectedId={task?.id || "main"}
          onSelectMain={onSelectMain}
          onSelectTask={onSelectTask}
          mainBusy={isMain && busy}
        />
      )}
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
        <div className="chat-messages">
          {isMain && busy && workingSince != null && !hasExecutionRow ? (
            <ExecutionView
              event={{ role: "execution", type: "pending", text: "", startedAt: workingSince }}
              steps={[]}
              onOpenPath={onOpenPath}
              onAnswer={sendAskAnswer}
            />
          ) : null}
          {messages.length === 0 ? (
            <p className="muted chat-empty">
              {sessionMode && !cwd ? "发一句开始聊天。" : "发一句，或在左边用 ⌘L 引用文件行。"}
            </p>
          ) : null}
          {messageRows.map(({ item, steps }, i) =>
            item.role === "execution" ? (
              <ExecutionView key={i} event={item} steps={steps} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
            ) : item.role === "acting" ? (
              <ActingSteps key={i} steps={steps} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
            ) : item.role === "tool" ? (
              <ToolCardView key={toolEventKey(item, i)} event={item} onOpenPath={onOpenPath} onAnswer={sendAskAnswer} />
            ) : (
              <Bubble
                key={i}
                role={item.role}
                text={item.text || (busy ? "…" : "")}
                images={item.images}
                onOpenPath={onOpenPath}
                onEdit={editSent}
              />
            ),
          )}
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
        ) : item.role === "tool" ? (
          <ToolCardView key={toolEventKey(item, i)} event={item} onOpenPath={onOpenPath} onAnswer={onAnswer} />
        ) : (
          <Bubble
            key={i}
            role={item.role === "user" ? "user" : "assistant"}
            text={item.text || ""}
            images={item.images}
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
