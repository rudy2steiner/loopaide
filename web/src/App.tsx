import { lazy, Suspense, useEffect, useRef, useState, type FormEvent } from "react";
import {
  createSession,
  deleteSession,
  getAgents,
  getDirectories,
  getSessions,
  getState,
  pickDirectory,
  postJson,
  renameSession,
  setSessionCwd,
  type AgentInfo,
  type AppState,
  type DirectorySnapshot,
  type Loop,
  type SessionInfo,
} from "./api";
import { ChatPage, sidebarSessions } from "./ChatPage";
import { SessionChip } from "./ChatUi";
import { DashboardPage } from "./DashboardPage";
import { LoopsPage } from "./LoopsPage";
import { agentLabel } from "./agentLabel";
import { currentStageId, detailLoop, displayStatus, stageRoundLabel } from "./loopView";
import { nativeSessionId, sessionFromList, sessionIdFromSearch, urlWithWorkerSession } from "./sessionId";
import { Sidebar, type SidebarPage } from "./Sidebar";

const LoopDetail = lazy(() =>
  import("./LoopDetail").then((module) => ({ default: module.LoopDetail })),
);

type Page = "chat" | "loops" | "dashboard" | "detail";

export function shouldSwitchSession(
  session: Pick<SessionInfo, "workerId" | "kind"> | null | undefined,
  nextKind: string,
): boolean {
  return Boolean(session?.workerId && session.kind && nextKind.trim() && session.kind !== nextKind.trim());
}

export async function runAppPoll<TState, TSessions>(deps: {
  loadState: () => Promise<TState>;
  loadSessions: () => Promise<TSessions>;
  onState: (value: TState) => void;
  onStateError: (error: unknown) => void;
  onSessions: (value: TSessions) => void;
}): Promise<void> {
  const stateRequest = deps.loadState().then(deps.onState, deps.onStateError);
  const sessionsRequest = deps.loadSessions().then(deps.onSessions, () => undefined);
  await Promise.all([stateRequest, sessionsRequest]);
}

export default function App() {
  const [page, setPage] = useState<Page>("chat");
  const [state, setState] = useState<AppState>({ loops: [] });
  const [sessions, setSessions] = useState<SessionInfo[]>([]);
  const [selectedWorkerId, setSelectedWorkerId] = useState<string | null>(null);
  const [selectedCreatedAt, setSelectedCreatedAt] = useState<string | null>(null);
  const [agents, setAgents] = useState<AgentInfo[]>([]);
  const [chatKind, setChatKind] = useState(() => {
    if (typeof window === "undefined") return "";
    try {
      return window.localStorage.getItem("loopaide:agent-kind") || "";
    } catch {
      return "";
    }
  });
  const [draftCwd, setDraftCwd] = useState("");
  const [apiError, setApiError] = useState<string | null>(null);
  const [connected, setConnected] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [selectedTaskId, setSelectedTaskId] = useState<string | null>(null);
  const [focus, setFocus] = useState<string>("main");
  const [selectedStage, setSelectedStage] = useState("f4");
  const [detailLoopId, setDetailLoopId] = useState<string | null>(null);
  const [renameTarget, setRenameTarget] = useState<{ id: string; title: string } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<{ id: string; title: string } | null>(null);
  const autoSelectedSession = useRef(false);
  const initialUrlSessionId = useRef(
    typeof window === "undefined" ? null : sessionIdFromSearch(window.location.search),
  );

  useEffect(() => {
    if (!chatKind) return;
    try {
      window.localStorage.setItem("loopaide:agent-kind", chatKind);
    } catch {
      // Ignore unavailable local storage.
    }
  }, [chatKind]);

  function syncSessionUrl(workerId: string | null, mode: "push" | "replace") {
    if (typeof window === "undefined") return;
    const next = urlWithWorkerSession(window.location.href, workerId);
    const current = `${window.location.pathname}${window.location.search}${window.location.hash}`;
    if (next === current) return;
    if (mode === "push") window.history.pushState(null, "", next);
    else window.history.replaceState(null, "", next);
  }

  function selectSessionFromNavigation(session: SessionInfo | null) {
    autoSelectedSession.current = true;
    setSelectedWorkerId(session?.workerId || null);
    setSelectedCreatedAt(session?.createdAt || null);
    setDraftCwd("");
    if (session?.kind) setChatKind(session.kind);
    setPage("chat");
  }

  useEffect(() => {
    let cancelled = false;
    async function poll() {
      await runAppPoll({
        loadState: getState,
        loadSessions: getSessions,
        onState: (next) => {
          if (cancelled) return;
          setState(next);
          setApiError(null);
          setConnected(true);
        },
        onStateError: (err) => {
          if (cancelled) return;
          setConnected(false);
          setApiError(err instanceof Error ? err.message : "无法连接本地服务");
        },
        onSessions: (next) => {
          if (cancelled) return;
          setSessions(next.sessions);
          if (!autoSelectedSession.current && next.sessions.length) {
            const requested = sessionFromList(next.sessions, initialUrlSessionId.current);
            if (initialUrlSessionId.current && !requested) {
              autoSelectedSession.current = true;
              setSelectedWorkerId(null);
              setSelectedCreatedAt(null);
              setNotice("找不到该会话，链接可能已失效");
              setPage("chat");
              return;
            }
            const selected =
              requested ??
              [...next.sessions].sort((a, b) => {
                const at = Date.parse(a.lastAt || a.createdAt || "") || 0;
                const bt = Date.parse(b.lastAt || b.createdAt || "") || 0;
                return bt - at;
              })[0];
            if (selected?.workerId) {
              autoSelectedSession.current = true;
              setNotice(null);
              setSelectedWorkerId(selected.workerId);
              setSelectedCreatedAt(selected.createdAt || null);
              if (selected.kind) setChatKind(selected.kind);
              initialUrlSessionId.current = nativeSessionId(selected.workerId);
              syncSessionUrl(selected.workerId, "replace");
            }
          }
        },
      });
    }
    void poll();
    const timer = setInterval(() => void poll(), 2000);
    return () => {
      cancelled = true;
      clearInterval(timer);
    };
  }, []);

  useEffect(() => {
    if (typeof window === "undefined") return;
    const onPopState = () => {
      const requestedId = sessionIdFromSearch(window.location.search);
      initialUrlSessionId.current = requestedId;
      const requested = sessionFromList(sessions, requestedId);
      if (requested) {
        selectSessionFromNavigation(requested);
        setNotice(null);
        const canonical = urlWithWorkerSession(window.location.href, requested.workerId);
        window.history.replaceState(null, "", canonical);
        return;
      }
      if (!requestedId) {
        selectSessionFromNavigation(null);
        setNotice(null);
        return;
      }
      selectSessionFromNavigation(null);
      setNotice("找不到该会话，链接可能已失效");
    };
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, [sessions]);

  useEffect(() => {
    let cancelled = false;
    void getAgents()
      .then((snap) => {
        if (cancelled) return;
        const discovered = snap.subAgents.filter((agent) => agent.discovered && agent.kind);
        setAgents(discovered);
        setChatKind((prev) => prev || discovered[0]?.kind || "");
      })
      .catch(() => {
        if (!cancelled) setAgents([]);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const inDetail = page === "detail";
  const loop = detailLoop(state, inDetail ? detailLoopId : null);
  const headerStatus = loop ? displayStatus(loop) : null;
  const sidebarPage: SidebarPage = page === "detail" ? "loops" : page;
  const selectedSession =
    sessions.find((item) => item.workerId === selectedWorkerId) ??
    sessions.find((item) => selectedCreatedAt && item.createdAt === selectedCreatedAt) ??
    null;

  useEffect(() => {
    if (selectedSession && selectedSession.workerId && selectedSession.workerId !== selectedWorkerId) {
      setSelectedWorkerId(selectedSession.workerId);
    }
  }, [selectedSession, selectedWorkerId]);
  const chatCwd = selectedSession?.cwd || draftCwd;
  const detailTasks = loop && inDetail ? loop.tasks ?? [] : [];

  useEffect(() => {
    if (selectedTaskId && detailTasks.length && !detailTasks.some((task) => task.id === selectedTaskId)) {
      setSelectedTaskId(null);
    }
  }, [selectedTaskId, detailTasks]);

  async function openLoop(id: string) {
    setNotice(null);
    setDetailLoopId(id);
    setState((prev) => ({ ...prev, currentLoopId: id }));
    setPage("detail");
    setSelectedTaskId(null);
    setFocus("main");
    const opened = state.loops.find((item) => item.id === id);
    if (opened) setSelectedStage(currentStageId(opened));
    try {
      await postJson("/api/use", { id });
    } catch (err) {
      setDetailLoopId(null);
      setNotice(err instanceof Error ? err.message : "切换循环失败");
    }
  }

  function newSession() {
    autoSelectedSession.current = true;
    setNotice(null);
    setSelectedWorkerId(null);
    setSelectedCreatedAt(null);
    setDraftCwd("");
    setPage("chat");
    initialUrlSessionId.current = null;
    syncSessionUrl(null, "push");
  }

  async function ensureSession(opts: { kind: string; cwd?: string }) {
    const created = await createSession({ kind: opts.kind, cwd: opts.cwd || undefined });
    if (!created.workerId) throw new Error("无法创建 agent 会话");
    setSessions((prev) => [created, ...prev.filter((item) => item.workerId !== created.workerId)]);
    setSelectedWorkerId(created.workerId);
    setSelectedCreatedAt(created.createdAt || null);
    setDraftCwd("");
    if (created.kind) setChatKind(created.kind);
    initialUrlSessionId.current = nativeSessionId(created.workerId);
    syncSessionUrl(created.workerId, "push");
    return created;
  }

  async function changeChatKind(nextKind: string) {
    const next = nextKind.trim();
    if (!next) return;
    if (!shouldSwitchSession(selectedSession, next)) {
      setChatKind(next);
      return;
    }
    setNotice(null);
    try {
      const created = await createSession({ kind: next, cwd: selectedSession?.cwd || undefined });
      if (!created.workerId) throw new Error("无法创建新的 agent 会话");
      setSessions((prev) => [created, ...prev.filter((item) => item.workerId !== created.workerId)]);
      setSelectedWorkerId(created.workerId);
      setSelectedCreatedAt(created.createdAt || null);
      setChatKind(created.kind || next);
      setPage("chat");
      initialUrlSessionId.current = nativeSessionId(created.workerId);
      syncSessionUrl(created.workerId, "push");
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "切换 agent 失败");
    }
  }

  async function bindCwd(path: string) {
    setNotice(null);
    try {
      if (selectedSession?.workerId) {
        const updated = await setSessionCwd(selectedSession.workerId, path);
        setSessions((prev) => prev.map((item) => (item.workerId === updated.workerId ? { ...item, ...updated } : item)));
        return;
      }
      if (!selectedSession?.workerId) {
        setDraftCwd(path);
        setPage("chat");
        return;
      }
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "选择工作区失败");
    }
  }

  async function removeWorkspace(cwd: string) {
    const path = cwd.trim();
    if (!path) return;
    const members = sessions.filter((item) => item.cwd?.trim() === path && item.workerId);
    if (!members.length) return;
    if (!window.confirm(`移除工作区“${path.split(/[\\/]/).filter(Boolean).pop() || path}”？\n会话会保留，但将变为普通聊天。`)) return;
    setNotice(null);
    try {
      const updated = await Promise.all(members.map((item) => setSessionCwd(item.workerId, "")));
      const byId = new Map(updated.map((item) => [item.workerId, item]));
      setSessions((prev) => prev.map((item) => byId.get(item.workerId) ? { ...item, ...byId.get(item.workerId) } : item));
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "移除工作区失败");
    }
  }

  return (
    <div className={`app theme-violet${inDetail ? " app-ide" : ""}`}>
      <header className="topbar">
        <div className="brand">
          <div className="mark">
            <img src="/agentloophub-mark.svg" alt="" />
          </div>
          Loop Aide {inDetail ? null : <span className="tagline">本地 agent 循环控制面</span>}
        </div>
        {inDetail && loop && headerStatus ? (
          <div className="loop-meta" title={loop.goal || loop.id}>
            <span className="loop-goal">{loop.goal || loop.id}</span>
            <span className={`badge ${headerStatus.badge}`}>{headerStatus.label}</span>
            <span className="muted mono">{stageRoundLabel(loop)}</span>
          </div>
        ) : (
          <div className="spacer" />
        )}
        {page === "chat" && selectedSession && !selectedSession.cwd && selectedSession.workerId ? (
          <SessionChip workerId={selectedSession.workerId} kind={selectedSession.kind} />
        ) : null}
        <div className="conn">
          <span className={`statusdot${connected ? "" : " bad"}`} />
          <span style={{ color: connected ? "var(--green)" : "var(--red)" }}>
            {connected ? "已连接" : apiError || "未连接"}
          </span>
        </div>
        {notice ? <span className="banner-err">{notice}</span> : null}
      </header>
      <div className={`shell${inDetail ? " shell-ide" : ""}`}>
        <Sidebar
          page={sidebarPage}
          sessions={sidebarSessions(sessions)}
          activeId={selectedWorkerId || undefined}
          onNew={() => void newSession()}
          onNav={(next) => setPage(next)}
          onSelectSession={(id) => {
            setSelectedWorkerId(id);
            const found = sessions.find((item) => item.workerId === id);
            setSelectedCreatedAt(found?.createdAt || null);
            if (found?.kind) setChatKind(found.kind);
            setPage("chat");
            initialUrlSessionId.current = nativeSessionId(id);
            syncSessionUrl(id, "push");
          }}
          onRenameSession={(id) => {
            const found = sessions.find((item) => item.workerId === id);
            setRenameTarget({ id, title: found?.title?.trim() || "新对话" });
          }}
          onDeleteSession={(id) => {
            const found = sessions.find((item) => item.workerId === id);
            setDeleteTarget({ id, title: found?.title?.trim() || "新对话" });
          }}
          onRemoveWorkspace={(cwd) => void removeWorkspace(cwd)}
        />
        <main className={`main${page === "chat" || inDetail ? " main-ide" : ""}`}>
          {page === "chat" ? (
            <ChatPage
              session={selectedSession}
              cwd={chatCwd}
              agents={agents}
              kind={chatKind || agents[0]?.kind || ""}
              onKind={(next) => void changeChatKind(next)}
              onNotice={setNotice}
              onBindCwd={(path) => void bindCwd(path)}
              onEnsureSession={ensureSession}
            />
          ) : page === "dashboard" ? (
            <DashboardPage loops={state.loops} onOpen={(id) => void openLoop(id)} onNew={() => setCreating(true)} />
          ) : page === "loops" ? (
            <LoopsPage
              loops={state.loops}
              currentId={state.currentLoopId}
              onOpen={(id) => void openLoop(id)}
              onNew={() => setCreating(true)}
            />
          ) : (
            <Suspense fallback={<div className="page-loading">正在加载循环详情…</div>}>
              <LoopDetail
                loop={loop}
                selectedTaskId={selectedTaskId}
                focus={focus}
                selectedStage={selectedStage}
                onSelectStage={setSelectedStage}
                onSelectTask={(id) => {
                  setSelectedTaskId(id);
                  setFocus(id);
                }}
                onSelectMain={() => setFocus("main")}
                onNotice={setNotice}
                onBack={() => {
                  setPage("loops");
                }}
                onMarkDone={(id) => {
                  void postJson("/api/done", { taskId: id }).catch((err) =>
                    setNotice(err instanceof Error ? err.message : "标记完成失败"),
                  );
                }}
                onMarkFail={(id) => {
                  void postJson("/api/fail", { taskId: id }).catch((err) =>
                    setNotice(err instanceof Error ? err.message : "标记失败失败"),
                  );
                }}
              />
            </Suspense>
          )}
        </main>
      </div>
      {creating ? (
        <NewLoopDialog
          onClose={() => setCreating(false)}
          onCreated={(id) => {
            setCreating(false);
            if (id) void openLoop(id);
            else {
              setPage("detail");
            }
          }}
        />
      ) : null}
      {renameTarget ? (
        <RenameSessionDialog
          initialTitle={renameTarget.title}
          onClose={() => setRenameTarget(null)}
          onConfirm={(title) => {
            const id = renameTarget.id;
            setRenameTarget(null);
            void renameSession(id, title)
              .then((updated) => {
                setSessions((prev) =>
                  prev.map((item) => (item.workerId === id ? { ...item, title: updated.title || title } : item)),
                );
              })
              .catch((err) => setNotice(err instanceof Error ? err.message : "重命名失败"));
          }}
        />
      ) : null}
      {deleteTarget ? (
        <DeleteSessionDialog
          title={deleteTarget.title}
          onClose={() => setDeleteTarget(null)}
          onConfirm={() => {
            const id = deleteTarget.id;
            setDeleteTarget(null);
            void deleteSession(id)
              .then(() => {
                const remaining = sessions.filter((item) => item.workerId !== id);
                setSessions(remaining);
                if (selectedWorkerId === id) {
                  const next = remaining[0];
                  setSelectedWorkerId(next?.workerId || null);
                  setSelectedCreatedAt(next?.createdAt || null);
                  if (next?.kind) setChatKind(next.kind);
                  initialUrlSessionId.current = nativeSessionId(next?.workerId);
                  syncSessionUrl(next?.workerId || null, "replace");
                }
              })
              .catch((err) => setNotice(err instanceof Error ? err.message : "删除失败"));
          }}
        />
      ) : null}
    </div>
  );
}

function RenameSessionDialog({
  initialTitle,
  onClose,
  onConfirm,
}: {
  initialTitle: string;
  onClose: () => void;
  onConfirm: (title: string) => void;
}) {
  const [value, setValue] = useState(initialTitle);
  const trimmed = value.trim();

  function submit(ev: FormEvent) {
    ev.preventDefault();
    if (!trimmed) return;
    onConfirm(trimmed);
  }

  return (
    <div className="overlay" onClick={onClose}>
      <form className="dialog session-manage-dialog" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div className="h2">重命名任务</div>
        <label className="field">
          <span>任务名称</span>
          <input
            value={value}
            maxLength={60}
            autoFocus
            onChange={(e) => setValue(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") {
                e.preventDefault();
                onClose();
              }
            }}
          />
        </label>
        <div className="actions">
          <button type="button" className="btn" onClick={onClose}>
            取消
          </button>
          <button type="submit" className="btn primary" disabled={!trimmed}>
            确认
          </button>
        </div>
      </form>
    </div>
  );
}

function DeleteSessionDialog({
  title,
  onClose,
  onConfirm,
}: {
  title: string;
  onClose: () => void;
  onConfirm: () => void;
}) {
  return (
    <div className="overlay" onClick={onClose}>
      <div className="dialog session-manage-dialog" onClick={(e) => e.stopPropagation()}>
        <div className="h2">删除任务</div>
        <p className="muted">确定要删除 “{title}” 吗？此操作不可恢复。</p>
        <div className="actions">
          <button type="button" className="btn" onClick={onClose}>
            取消
          </button>
          <button type="button" className="btn danger" onClick={onConfirm}>
            删除
          </button>
        </div>
      </div>
    </div>
  );
}

function kindLabel(kind?: string) {
  return agentLabel(kind);
}

export function NewLoopDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (id?: string) => void }) {
  const [name, setName] = useState("");
  const [goal, setGoal] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [mains, setMains] = useState<AgentInfo[] | null>(null);
  const [main, setMain] = useState("");
  const [dirs, setDirs] = useState<DirectorySnapshot | null>(null);
  const [workspace, setWorkspace] = useState("");
  const [pathInput, setPathInput] = useState("");
  const [fallbackOpen, setFallbackOpen] = useState(false);
  const [picking, setPicking] = useState(false);

  useEffect(() => {
    let cancelled = false;
    void (async () => {
      try {
        const snap = await getAgents();
        if (cancelled) return;
        const fromMain = snap.mainAgents.filter((agent) => agent.discovered && agent.kind);
        const list = fromMain.length
          ? fromMain
          : snap.subAgents.filter((agent) => agent.discovered && agent.selectableAsMain !== false && agent.kind);
        setMains(list);
        if (list.length) setMain(list[0].kind);
      } catch {
        if (!cancelled) {
          setMains(null);
          setErr("无法加载 Agent");
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  async function browse(path: string) {
    setErr(null);
    try {
      const next = await getDirectories(path);
      setDirs(next);
      setPathInput(next.path);
      setFallbackOpen(true);
    } catch (error) {
      setErr(error instanceof Error ? error.message : "无法打开目录");
    }
  }

  async function chooseWorkspace() {
    if (picking) return;
    setPicking(true);
    setErr(null);
    try {
      const picked = await pickDirectory(workspace);
      if (!picked.cancelled && picked.path) {
        setWorkspace(picked.path);
        setPathInput(picked.path);
        setFallbackOpen(false);
      }
    } catch (error) {
      setErr(error instanceof Error ? `${error.message}，可改用下方目录浏览器。` : "无法打开 Finder");
      await browse(workspace);
    } finally {
      setPicking(false);
    }
  }

  async function submit(ev: FormEvent) {
    ev.preventDefault();
    const normalizedName = name.trim();
    if (
      !/^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/.test(normalizedName) ||
      /^[0-9a-f]+$/.test(normalizedName)
    ) {
      setErr("Loop name 请使用有意义的 kebab-case，例如 domain-watch");
      return;
    }
    if (!goal.trim()) {
      setErr("请填写目标");
      return;
    }
    if (!workspace) {
      setErr("请选择工作区");
      return;
    }
    if (mains && mains.length === 0) {
      setErr("未发现可用主 agent，请安装 agent 或 codex");
      return;
    }
    if (!main) {
      setErr("请选择主 agent");
      return;
    }
    setBusy(true);
    setErr(null);
    try {
      const body = {
        new: true as const,
        name: normalizedName,
        goal: goal.trim(),
        workspace,
        main,
      };
      const created = (await postJson("/api/plan", body)) as Loop | undefined;
      onCreated(created && typeof created.id === "string" ? created.id : undefined);
    } catch (error) {
      setErr(error instanceof Error ? error.message : "创建失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="overlay" onClick={onClose}>
      <form className="dialog new-loop-dialog" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div className="h2">新建循环</div>
        <div className="muted">名称即 Loop ID，产物写入所选工作区的 loopspec/loops/名称。</div>
        <label className="field">
          <span>Loop name</span>
          <input
            value={name}
            placeholder="domain-watch"
            pattern="[a-z][a-z0-9]*(?:-[a-z0-9]+)*"
            onChange={(e) => setName(e.target.value.toLowerCase().replace(/\s+/g, "-"))}
            autoFocus
            required
          />
          <span className="muted">小写字母、数字和横线；创建后不可改。</span>
        </label>
        <label className="field">
          <span>目标</span>
          <textarea value={goal} placeholder="一句话目标" onChange={(e) => setGoal(e.target.value)} required />
        </label>
        <div className="field">
          <span>工作区</span>
          <div className={`native-workspace-picker${workspace ? " selected" : ""}`}>
            <div className="native-workspace-path" title={workspace}>
              <svg width="16" height="16" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
                <path strokeLinecap="round" strokeLinejoin="round" d="M3 7h6l2 2h10v10H3V7z" />
              </svg>
              <span>{workspace || "尚未选择工作区"}</span>
            </div>
            <button className="btn native-workspace-button" type="button" disabled={picking} onClick={() => void chooseWorkspace()}>
              {picking ? "等待 Finder…" : "在 Finder 中选择…"}
            </button>
          </div>
          {fallbackOpen ? (
            <div className="directory-fallback">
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
                className={`workspace-choice${workspace === dirs?.path ? " selected" : ""}`}
                onClick={() => dirs && setWorkspace(dirs.path)}
              >
                {workspace === dirs?.path ? "✓ 已选择" : "选择当前目录"}：{dirs?.path || "加载中…"}
              </button>
            </div>
          ) : null}
        </div>
        <label className="field">
          <span>主 Agent</span>
          <select value={main} onChange={(e) => setMain(e.target.value)} required>
            <option value="">请选择</option>
            {mains?.map((agent) => (
              <option key={agent.kind} value={agent.kind}>
                {kindLabel(agent.kind)}
              </option>
            ))}
          </select>
        </label>
        {mains && mains.length === 0 ? <p className="err">未发现 agent / codex，请先安装后再建循环。</p> : null}
        {err ? <p className="err">{err}</p> : null}
        <div className="actions">
          <button type="button" className="btn" onClick={onClose}>
            取消
          </button>
          <button
            className="btn primary"
            disabled={busy || !name.trim() || !goal.trim() || !workspace || !main || (mains !== null && mains.length === 0)}
          >
            创建
          </button>
        </div>
      </form>
    </div>
  );
}
