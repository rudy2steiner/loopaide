import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { getDirectories, pickDirectory, type AgentInfo, type DirectorySnapshot, type SessionInfo } from "./api";
import { ChatPanel, type ChatHandle } from "./ChatUi";
import { LANDING_PROMPTS, landingGreeting, showLandingIntro } from "./chatLanding";
import { sessionStatusRows } from "./loopView";
import { nativeSessionId } from "./sessionId";
import { workspaceName, type SidebarSession } from "./Sidebar";
import { useResizableChat } from "./resizableChat";
import { useLocalTerminal } from "./ShellTerminal";
import { gitTabLabel } from "./workspacePane";
import { workspaceRelPath } from "./workspaceFiles";

const WorkspaceView = lazy(() =>
  import("./WorkspaceView").then((module) => ({ default: module.WorkspaceView })),
);

export function sidebarSessions(sessions: SessionInfo[]): SidebarSession[] {
  return sessionStatusRows(
    sessions.map((session) => ({
      id: session.workerId,
      title: session.title?.trim() || "新对话",
      kind: session.kind,
      activity: session.activity,
    })),
  ).map((row) => ({
    id: row.id,
    title: row.title,
    activity: row.activity,
    blocked: row.blocked,
    cwd: sessions.find((session) => session.workerId === row.id)?.cwd || "",
  }));
}

export function ChatPage({
  session,
  cwd,
  agents,
  kind,
  onKind,
  onNotice,
  onBindCwd,
  onEnsureSession,
}: {
  session?: SessionInfo | null;
  cwd: string;
  agents: AgentInfo[];
  kind: string;
  onKind: (kind: string) => void;
  onNotice: (msg: string | null) => void;
  onBindCwd?: (cwd: string) => void;
  onEnsureSession?: (opts: { kind: string; cwd?: string }) => Promise<SessionInfo>;
}) {
  const [wsPath, setWsPath] = useState("");
  const [pane, setPane] = useState<"files" | "git" | "search">("files");
  const [workspaceOpen, setWorkspaceOpen] = useState(Boolean(session?.workerId && (session?.cwd || cwd).trim()));
  const previousWorkerId = useRef(session?.workerId);
  const chatRef = useRef<ChatHandle>(null);
  const [draft, setDraft] = useState("");
  const [busy, setBusy] = useState(false);
  const [workingSince, setWorkingSince] = useState<number | null>(null);
  const chatResize = useResizableChat();
  const workspace = (session?.cwd || cwd || "").trim();
  const hasWorkspace = Boolean(workspace);
  useEffect(() => {
    const previous = previousWorkerId.current;
    // Switching between existing sessions follows that session's editor state.
    // Draft -> first message and cwd-only changes keep the current landing mode.
    if (previous && !session?.workerId) {
      setWorkspaceOpen(false);
    } else if (previous && session?.workerId && previous !== session.workerId) {
      // A new/switching session must not implicitly open the editor. Opening
      // it here remounts the chat split during the first send and can make the
      // just-submitted user message appear to disappear. The user can open it
      // explicitly with the workspace handle/tab.
      setWorkspaceOpen(false);
    }
    previousWorkerId.current = session?.workerId;
  }, [session?.workerId, workspace]);
  const term = useLocalTerminal(session?.workerId || workspace || "chat", workspace);

  function citeIntoChat(token: string) {
    chatRef.current?.insertCite(token);
    chatRef.current?.focusInput();
  }

  const chat = (
    <ChatPanel
      ref={chatRef}
      workerId={session?.workerId}
      title={session?.title?.trim() || (session ? "新对话" : "")}
      kind={kind}
      cwd={workspace || undefined}
      agents={agents}
      onKind={onKind}
      workspaceSlot={
        <WorkspaceChip
          cwd={workspace}
          onPick={(path) => onBindCwd?.(path)}
        />
      }
      landing={!workspaceOpen}
      onDraftChange={setDraft}
      onEnsureSession={onEnsureSession}
      onNotice={onNotice}
      busy={busy}
      onBusyChange={setBusy}
      workingSince={workingSince}
      onWorkingSinceChange={setWorkingSince}
      onOpenPath={(p) => {
        setWsPath(workspaceRelPath(workspace, p));
        setPane("files");
        if (hasWorkspace) setWorkspaceOpen(true);
      }}
    />
  );

  if (!workspaceOpen) {
    const intro = showLandingIntro({ workerId: session?.workerId, draft });
    return (
      <section className="page-ide chat-plain chat-landing landing-mist">
        {session?.workerId ? (
          <div className="landing-page-title">{session.title?.trim() || "新对话"}</div>
        ) : null}
        {hasWorkspace && !workspaceOpen ? (
          <button
            type="button"
            className="workspace-reopen-handle"
            title="打开编辑器"
            aria-label="打开编辑器"
            onClick={() => setWorkspaceOpen(true)}
          >
            <span aria-hidden="true">›</span>
          </button>
        ) : null}
        <div className="chat-plain-body">
          {intro ? (
            <div className="chat-landing-intro">
              <h1>{landingGreeting()}</h1>
              <p>选一个工作区，或直接发第一句。</p>
              <div className="chat-landing-prompts">
                {LANDING_PROMPTS.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    className="chat-landing-prompt"
                    onClick={() => {
                      chatRef.current?.setDraft(item.prompt);
                    }}
                  >
                    {item.label}
                  </button>
                ))}
              </div>
            </div>
          ) : null}
          {chat}
        </div>
      </section>
    );
  }

  return (
    <section className="page-ide" style={chatResize.style}>
      <div className="ide-split" ref={chatResize.splitRef}>
        <div className="ide-main">
          <div className="file-tabs">
            <button
              className={`file-tab${pane === "files" ? " active" : ""}`}
              type="button"
              onClick={() => setPane("files")}
            >
              工作区
            </button>
            <button
              className={`file-tab${pane === "git" ? " active" : ""}`}
              type="button"
              onClick={() => setPane("git")}
            >
              {gitTabLabel(0)}
            </button>
            <button
              className={`file-tab${pane === "search" ? " active" : ""}`}
              type="button"
              onClick={() => setPane("search")}
            >
              搜索
            </button>
            <span className="spacer" />
            <button type="button" className="file-tab" title="收起编辑器" onClick={() => setWorkspaceOpen(false)}>
              收起编辑器
            </button>
            <button
              type="button"
              className={`file-tab${term.open ? " active" : ""}`}
              title="终端 ⌃`"
              onClick={term.toggle}
            >
              终端
            </button>
          </div>
          <div className="ide-editor-stack">
            <Suspense fallback={<div className="workspace-loading">正在加载工作区…</div>}>
              <WorkspaceView
                cwd={workspace}
                sessionId={nativeSessionId(session?.workerId) || undefined}
                path={wsPath}
                pane={pane}
                onPane={setPane}
                onPath={setWsPath}
                onCite={citeIntoChat}
                onCiteTerm={term.paste}
                termOpen={term.open}
                onFocusChat={() => chatRef.current?.focusInput()}
                onCursor={(p) => setWsPath(p)}
                below={term.panel}
                onOpenTerminal={term.openAt}
              />
            </Suspense>
          </div>
        </div>
        <aside className="ide-chat">
          <div
            className="chat-resizer"
            {...chatResize.separatorProps}
            title="拖动调整宽度 · 双击收起编辑器"
            onDoubleClick={() => setWorkspaceOpen(false)}
          />
          {chat}
        </aside>
      </div>
    </section>
  );
}

function WorkspaceChip({ cwd, onPick }: { cwd: string; onPick: (path: string) => void }) {
  const [open, setOpen] = useState(false);
  const [picking, setPicking] = useState(false);
  const rootRef = useRef<HTMLDivElement | null>(null);
  const [dirs, setDirs] = useState<DirectorySnapshot | null>(null);
  const [pathInput, setPathInput] = useState("");
  const [err, setErr] = useState<string | null>(null);
  const label = cwd.trim() ? workspaceName(cwd) : "选择工作区";

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    void getDirectories(cwd)
      .then((next) => {
        if (cancelled) return;
        setDirs(next);
        setPathInput(next.path);
        setErr(null);
      })
      .catch((error) => {
        if (!cancelled) setErr(error instanceof Error ? error.message : "无法打开目录");
      });
    return () => {
      cancelled = true;
    };
  }, [open, cwd]);

  useEffect(() => {
    if (!open) return;
    const closeOutside = (event: PointerEvent) => {
      const target = event.target as Node | null;
      if (target && !rootRef.current?.contains(target)) setOpen(false);
    };
    const closeOnEscape = (event: KeyboardEvent) => {
      if (event.key === "Escape") setOpen(false);
    };
    document.addEventListener("pointerdown", closeOutside);
    document.addEventListener("keydown", closeOnEscape);
    return () => {
      document.removeEventListener("pointerdown", closeOutside);
      document.removeEventListener("keydown", closeOnEscape);
    };
  }, [open]);

  async function browse(path: string) {
    setErr(null);
    try {
      const next = await getDirectories(path);
      setDirs(next);
      setPathInput(next.path);
    } catch (error) {
      setErr(error instanceof Error ? error.message : "无法打开目录");
    }
  }

  async function chooseNative() {
    if (picking) return;
    setPicking(true);
    setErr(null);
    try {
      const result = await pickDirectory(cwd);
      if (!result.cancelled && result.path) {
        onPick(result.path);
        setOpen(false);
      }
    } catch (error) {
      setErr(error instanceof Error ? error.message : "无法打开 Finder");
      setOpen(true);
    } finally {
      setPicking(false);
    }
  }

  return (
    <div ref={rootRef} className="cwd-chip-wrap">
      <button
        type="button"
        className="cwd-chip"
        title={cwd ? `当前工作区：${cwd}` : "在 Finder 中选择工作区"}
        aria-label="在 Finder 中选择工作区"
        disabled={picking}
        onClick={() => void chooseNative()}
      >
        <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
          <path strokeLinecap="round" strokeLinejoin="round" d="M3 7h6l2 2h10v10H3V7z" />
        </svg>
        {label}
        <span className="cwd-chip-caret">{picking ? "…" : "↗"}</span>
      </button>
      {open ? (
        <div className="cwd-picker">
          <div className="path-bar">
            <input value={pathInput} onChange={(e) => setPathInput(e.target.value)} />
            <button className="btn small" type="button" onClick={() => void browse(pathInput)}>
              打开
            </button>
          </div>
          <div className="directory-picker">
            {dirs?.parent ? (
              <button type="button" onClick={() => void browse(dirs.parent)}>
                <span>↩</span>
                <span>上级目录</span>
              </button>
            ) : null}
            {dirs?.directories.map((dir) => (
              <button key={dir.path} type="button" onClick={() => void browse(dir.path)} title={dir.path}>
                <span>▸</span>
                <span>{dir.name}</span>
              </button>
            ))}
          </div>
          <button
            type="button"
            className="workspace-choice"
            disabled={!dirs?.path}
            onClick={() => {
              if (!dirs?.path) return;
              onPick(dirs.path);
              setOpen(false);
            }}
          >
            选择当前目录：{dirs?.path || "加载中…"}
          </button>
          {err ? <p className="err">{err}</p> : null}
        </div>
      ) : null}
    </div>
  );
}
