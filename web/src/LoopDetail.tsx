import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  ApiError,
  getArtifact,
  getChanges,
  openInCursor,
  postJson,
  type ChangeFile,
  type Loop,
  type Task,
} from "./api";
import { ChatPanel, type ChatHandle } from "./ChatUi";
import {
  applyBlockedReason,
  badgeClass,
  currentStageId,
  cyclicIds,
  formatGapList,
  gapMessages,
  focusedTask,
  mergeDagTasks,
  nodeAlert,
  parseTasksMd,
  stageStatus,
  STAGES,
  statusLabel,
  superviseTaskActions,
} from "./loopView";
import { WorkspaceView } from "./WorkspaceView";
import { useResizableChat } from "./resizableChat";
import { useLocalTerminal } from "./ShellTerminal";
import { gitTabLabel } from "./workspacePane";
import { workspaceRelPath } from "./workspaceFiles";

const SPEC_FILES = ["goal.md", "spec.md", "design.md", "tasks.md"] as const;
type SpecFile = (typeof SPEC_FILES)[number];

const STAGE_ARTIFACT: Record<string, { name: string; editable: boolean } | null> = {
  f1: { name: "goal.md", editable: true },
  f2: { name: "trigger.json", editable: false },
  f3: { name: "design.md", editable: true },
  f4: null,
  f5: { name: "verify.md", editable: true },
  f6: { name: "decisions.md", editable: true },
  f7: { name: "exit.md", editable: true },
};

export function LoopDetail({
  loop,
  focus,
  selectedTaskId,
  selectedStage,
  onSelectStage,
  onSelectTask,
  onSelectMain,
  onNotice,
  onBack,
  onMarkDone,
  onMarkFail,
}: {
  loop?: Loop;
  focus: string;
  selectedTaskId: string | null;
  selectedStage: string;
  onSelectStage: (id: string) => void;
  onSelectTask: (id: string) => void;
  onSelectMain: () => void;
  onNotice: (msg: string | null) => void;
  onBack: () => void;
  onMarkDone: (id: string) => void;
  onMarkFail: (id: string) => void;
}) {
  if (!loop) {
    return (
      <section className="page">
        <p className="muted">请先在「循环」中选择或新建一个循环。</p>
      </section>
    );
  }

  return (
    <RunWorkspace
      loop={loop}
      focus={focus}
      selectedTaskId={selectedTaskId}
      selectedStage={selectedStage}
      onSelectStage={onSelectStage}
      onSelectTask={onSelectTask}
      onSelectMain={onSelectMain}
      onNotice={onNotice}
      onBack={onBack}
      onMarkDone={onMarkDone}
      onMarkFail={onMarkFail}
    />
  );
}

export function SpecWorkspace({
  loop,
  onNotice,
  onBack,
  onLeaveSpec,
}: {
  loop: Loop;
  onNotice: (msg: string | null) => void;
  onBack: () => void;
  onLeaveSpec?: () => void;
}) {
  const [dagOpen, setDagOpen] = useState(false);
  const [files, setFiles] = useState<Record<SpecFile, string>>({
    "goal.md": loop.goal || "",
    "spec.md": "",
    "design.md": "",
    "tasks.md": "",
  });
  const [wsPath, setWsPath] = useState("");
  const [wsLine, setWsLine] = useState<number | undefined>();
  const [pane, setPane] = useState<"files" | "git" | "search">("files");
  const [applyGaps, setApplyGaps] = useState<string[] | null>(null);
  const [changeFiles, setChangeFiles] = useState<ChangeFile[]>([]);
  const saved = useRef<Record<SpecFile, string>>(files);
  const chatRef = useRef<ChatHandle>(null);
  const blocked = applyBlockedReason(loop);
  const stateGaps = gapMessages(loop);
  const shownGaps = applyGaps ?? (stateGaps.length ? stateGaps : blocked ? [blocked] : []);

  const loadArtifacts = useCallback(async () => {
    const next = { ...saved.current };
    await Promise.all(
      SPEC_FILES.map(async (name) => {
        try {
          const text = await getArtifact(name);
          if (text != null) next[name] = text;
        } catch {
          /* keep local */
        }
      }),
    );
    saved.current = next;
    setFiles(next);
  }, []);

  useEffect(() => {
    setFiles({
      "goal.md": loop.goal || "",
      "spec.md": "",
      "design.md": "",
      "tasks.md": "",
    });
    setApplyGaps(null);
    void loadArtifacts();
  }, [loop.id, loadArtifacts]);

  useEffect(() => {
    const taskId = loop.tasks?.[0]?.id;
    if (!taskId) return;
    void getChanges(taskId)
      .then((next) => setChangeFiles(next.files))
      .catch(() => setChangeFiles([]));
  }, [loop.id, loop.tasks]);

  const dagTasks = useMemo(
    () => mergeDagTasks(parseTasksMd(files["tasks.md"]), loop.tasks ?? []),
    [loop.tasks, files],
  );
  const cycle = useMemo(() => cyclicIds(dagTasks), [dagTasks]);

  function citeIntoChat(token: string) {
    chatRef.current?.insertCite(token);
    chatRef.current?.focusInput();
  }

  const applyTitle = blocked || shownGaps.join("；") || "Apply";
  const chatResize = useResizableChat();
  const term = useLocalTerminal(loop.id);

  return (
    <section className="page-ide" style={chatResize.style}>
      <div className="loop-chrome">
        <button className="nav crumb" onClick={onBack} type="button">
          循环
        </button>
        <StageStrip loop={loop} selected={currentStageId(loop)} onSelect={() => undefined} lookOnly />
        {shownGaps.length && (blocked || applyGaps) ? (
          <span className="err chrome-gap" title={shownGaps.join("；")}>
            {shownGaps[0]}
            {shownGaps.length > 1 ? ` 等 ${shownGaps.length} 项` : ""}
          </span>
        ) : null}
        <div className="spacer" />
        <button type="button" className={`btn small${dagOpen ? " primary" : ""}`} onClick={() => setDagOpen((v) => !v)}>
          任务图
        </button>
        <OpenCursorButton loop={loop} path={wsPath} line={wsLine} onNotice={onNotice} />
        <button
          className="btn primary"
          disabled={!!blocked || loop.applyReady === false}
          title={applyTitle}
          onClick={() => {
            void (async () => {
              onNotice(null);
              setApplyGaps(null);
              try {
                await postJson("/api/apply", {});
                onLeaveSpec?.();
              } catch (err) {
                const gaps =
                  err instanceof ApiError && err.gaps.length
                    ? formatGapList(err.gaps)
                    : [err instanceof Error ? err.message : "Apply 失败"];
                setApplyGaps(gaps);
                onNotice(gaps.join("；"));
              }
            })();
          }}
        >
          Apply
        </button>
      </div>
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
              {gitTabLabel(changeFiles.length)}
            </button>
            <button
              className={`file-tab${pane === "search" ? " active" : ""}`}
              type="button"
              onClick={() => setPane("search")}
            >
              搜索
            </button>
            <span className="spacer" />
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
            <WorkspaceView
              taskId={loop.tasks?.[0]?.id}
              cwd={loop.workspace}
              path={wsPath}
              pane={pane}
              onPane={setPane}
              onPath={setWsPath}
              onCite={citeIntoChat}
              onCiteTerm={term.paste}
              termOpen={term.open}
              onFocusChat={() => chatRef.current?.focusInput()}
              onCursor={(p, line) => {
                setWsPath(p);
                setWsLine(line);
              }}
              below={term.panel}
              onOpenTerminal={term.openAt}
            />
          </div>
        </div>
        <aside className="ide-chat">
          <div className="chat-resizer" {...chatResize.separatorProps} />
          <ChatPanel
            ref={chatRef}
            loop={loop}
            onNotice={onNotice}
            onTurnDone={() => void loadArtifacts()}
            onOpenPath={(p) => {
              setWsPath(workspaceRelPath(loop.workspace, p));
              setPane("files");
            }}
            changeFiles={changeFiles}
          />
        </aside>
      </div>
      {dagOpen ? <DagDrawer tasks={dagTasks} cycle={cycle} onClose={() => setDagOpen(false)} /> : null}
    </section>
  );
}

function RunWorkspace({
  loop,
  focus,
  selectedTaskId,
  selectedStage,
  onSelectTask,
  onSelectMain,
  onNotice,
  onBack,
  onMarkDone,
  onMarkFail,
}: {
  loop: Loop;
  focus: string;
  selectedTaskId: string | null;
  selectedStage: string;
  onSelectStage: (id: string) => void;
  onSelectTask: (id: string) => void;
  onSelectMain: () => void;
  onNotice: (msg: string | null) => void;
  onBack: () => void;
  onMarkDone: (id: string) => void;
  onMarkFail: (id: string) => void;
}) {
  const art = STAGE_ARTIFACT[selectedStage] ?? null;
  const [leftTab, setLeftTab] = useState<"artifact" | "workspace">("workspace");
  const [pane, setPane] = useState<"files" | "git" | "search">("files");
  const [dagOpen, setDagOpen] = useState(false);
  const [artifact, setArtifact] = useState("");
  const [wsPath, setWsPath] = useState("");
  const [wsLine, setWsLine] = useState<number | undefined>();
  const [changeFiles, setChangeFiles] = useState<ChangeFile[]>([]);
  const saved = useRef("");
  const chatRef = useRef<ChatHandle>(null);

  const stageTasks = loop.tasks ?? [];
  const selected = stageTasks.find((task) => task.id === selectedTaskId) ?? stageTasks[0];
  const chatTask = focusedTask(loop, focus);
  const cycle = useMemo(() => cyclicIds(loop.tasks ?? []), [loop.tasks]);

  useEffect(() => {
    setLeftTab("workspace");
    setPane("files");
  }, [selectedStage, art]);

  useEffect(() => {
    if (!art) {
      setArtifact("");
      saved.current = "";
      return;
    }
    let cancelled = false;
    void (async () => {
      try {
        const text = await getArtifact(art.name);
        if (cancelled) return;
        const next = text ?? "";
        setArtifact(next);
        saved.current = next;
      } catch {
        if (!cancelled) {
          setArtifact("");
          saved.current = "";
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [loop.id, art]);

  useEffect(() => {
    const taskId = selected?.id || loop.tasks?.[0]?.id;
    if (!taskId) return;
    void getChanges(taskId)
      .then((next) => setChangeFiles(next.files))
      .catch(() => setChangeFiles([]));
  }, [selected?.id, loop.tasks, loop.id]);

  async function persistArtifact(text: string) {
    if (!art || !art.editable || saved.current === text) return;
    try {
      await postJson("/api/stage/artifact", { name: art.name, text });
      saved.current = text;
    } catch (err) {
      onNotice(err instanceof Error ? err.message : "保存产物失败");
    }
  }

  function citeIntoChat(token: string) {
    chatRef.current?.insertCite(token);
    chatRef.current?.focusInput();
  }

  function openPath(path: string, line?: number) {
    setWsPath(workspaceRelPath(loop.workspace, path));
    setWsLine(line);
    setLeftTab("workspace");
    setPane("files");
  }

  const chatResize = useResizableChat();
  const term = useLocalTerminal(loop.id);

  return (
    <section className="page-ide" style={chatResize.style}>
      <div className="loop-chrome">
        <button className="nav crumb" onClick={onBack} type="button">
          循环
        </button>
        <div className="spacer" />
        {chatTask && (chatTask.status === "stuck" || chatTask.status === "failed") ? (
          <SuperviseChrome task={chatTask} loop={loop} onNotice={onNotice} />
        ) : null}
        <button type="button" className={`btn small${dagOpen ? " primary" : ""}`} onClick={() => setDagOpen((v) => !v)}>
          任务图
        </button>
        <OpenCursorButton loop={loop} task={selected} path={wsPath} line={wsLine} onNotice={onNotice} />
      </div>
      <div className="ide-split" ref={chatResize.splitRef}>
        <div className="ide-main">
          <div className="file-tabs">
            <button
              className={`file-tab${leftTab === "workspace" && pane === "files" ? " active" : ""}`}
              onClick={() => {
                setLeftTab("workspace");
                setPane("files");
              }}
            >
              工作区
            </button>
            <button
              className={`file-tab${leftTab === "workspace" && pane === "git" ? " active" : ""}`}
              onClick={() => {
                setLeftTab("workspace");
                setPane("git");
              }}
            >
              {gitTabLabel(changeFiles.length)}
            </button>
            <button
              className={`file-tab${leftTab === "workspace" && pane === "search" ? " active" : ""}`}
              onClick={() => {
                setLeftTab("workspace");
                setPane("search");
              }}
            >
              搜索
            </button>
            <span className="spacer" />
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
          {leftTab === "artifact" && art ? (
            <>
            <ArtifactEditor
              name={art.name}
              value={artifact}
              readOnly={!art.editable}
              onChange={setArtifact}
              onPersist={(_name, text) => void persistArtifact(text)}
            />
            {term.panel}
            </>
          ) : (
            <WorkspaceView
              taskId={selected?.id || loop.tasks?.[0]?.id}
              cwd={loop.workspace}
              path={wsPath}
              pane={pane}
              onPane={(next) => {
                setLeftTab("workspace");
                setPane(next);
              }}
              onPath={(p) => {
                setWsPath(p);
                if (pane === "files") setLeftTab("workspace");
              }}
              onCite={citeIntoChat}
              onCiteTerm={term.paste}
              termOpen={term.open}
              onFocusChat={() => chatRef.current?.focusInput()}
              onCursor={(p, line) => {
                setWsPath(p);
                setWsLine(line);
              }}
              below={term.panel}
              onOpenTerminal={term.openAt}
            />
          )}
          </div>
        </div>
        <aside className="ide-chat">
          <div className="chat-resizer" {...chatResize.separatorProps} />
          <ChatPanel
            ref={chatRef}
            loop={loop}
            task={chatTask}
            onNotice={onNotice}
            onSelectTask={onSelectTask}
            onSelectMain={onSelectMain}
            onOpenPath={openPath}
            changeFiles={changeFiles}
            onMarkDone={chatTask ? () => onMarkDone(chatTask.id) : undefined}
            onMarkFail={chatTask ? () => onMarkFail(chatTask.id) : undefined}
          />
        </aside>
      </div>
      {dagOpen ? (
        <DagDrawer
          tasks={loop.tasks ?? []}
          cycle={cycle}
          onClose={() => setDagOpen(false)}
          onSelect={(id) => {
            onSelectTask(id);
            setDagOpen(false);
          }}
        />
      ) : null}
    </section>
  );
}

function ArtifactEditor({
  name,
  value,
  onChange,
  onPersist,
  readOnly,
}: {
  name: string;
  value: string;
  onChange: (text: string) => void;
  onPersist: (name: string, text: string) => void;
  readOnly?: boolean;
}) {
  const timer = useRef<number | null>(null);
  useEffect(() => {
    return () => {
      if (timer.current) window.clearTimeout(timer.current);
    };
  }, []);
  return (
    <textarea
      className="spec-editor"
      readOnly={readOnly}
      value={value}
      placeholder={`${name} — 落在 loop 目录，不写业务仓库`}
      onChange={(e) => {
        const text = e.target.value;
        onChange(text);
        if (readOnly) return;
        if (timer.current) window.clearTimeout(timer.current);
        timer.current = window.setTimeout(() => onPersist(name, text), 500);
      }}
      onBlur={(e) => {
        if (readOnly) return;
        if (timer.current) window.clearTimeout(timer.current);
        onPersist(name, e.target.value);
      }}
    />
  );
}

function StageStrip({
  loop,
  selected,
  onSelect,
  lookOnly = false,
}: {
  loop: Loop;
  selected: string;
  onSelect: (id: string) => void;
  lookOnly?: boolean;
}) {
  return (
    <div className="stage-strip compact" aria-label="F1 到 F7">
      {STAGES.map((stage) => {
        const info = stageStatus(loop, stage.id);
        const active = selected === stage.id;
        const stale = !!info?.stale;
        return (
          <button
            key={stage.id}
            type="button"
            className={`stage-chip${active ? " active" : ""}${stale ? " stale" : ""}`}
            disabled={lookOnly}
            title={`${stage.fn} ${stage.name}${stale ? " · 过期" : ""}`}
            onClick={() => onSelect(stage.id)}
          >
            {stage.fn}
          </button>
        );
      })}
    </div>
  );
}

function DagDrawer({
  tasks,
  cycle,
  onClose,
  onSelect,
}: {
  tasks: Task[];
  cycle: Set<string>;
  onClose: () => void;
  onSelect?: (id: string) => void;
}) {
  return (
    <div className="dag-drawer" role="dialog" aria-label="任务图">
      <div className="dag-drawer-bar">
        <b>任务图</b>
        <span className="muted">
          {cycle.size ? "依赖有环，节点标红。" : "同一列无前置的节点 Apply 后可并行。"}
        </span>
        <div className="spacer" />
        <button type="button" className="btn small" onClick={onClose}>
          关闭
        </button>
      </div>
      <DagView tasks={tasks} cycle={cycle} onSelect={onSelect} />
    </div>
  );
}

function DagView({
  tasks,
  cycle,
  onSelect,
}: {
  tasks: Task[];
  cycle: Set<string>;
  onSelect?: (id: string) => void;
}) {
  if (tasks.length === 0) {
    return <p className="muted">尚无节点。用 Chat 或编辑 tasks.md 长出图。</p>;
  }
  const grouped = STAGES.map((stage) => ({
    stage,
    nodes: tasks.filter((task) => (task.stage || "f4").toLowerCase() === stage.id),
  })).filter((group) => group.nodes.length > 0);
  const columns = grouped.length ? grouped : [{ stage: STAGES[3], nodes: tasks }];
  return (
    <div className="dag">
      {columns.map((col, index) => (
        <div key={col.stage.id} className="dag-col-wrap">
          {index > 0 ? (
            <div className="dag-arrow" aria-hidden>
              →
            </div>
          ) : null}
          <div className="dag-col">
            <div className="kicker">
              {col.stage.fn} {col.stage.name}
              {col.nodes.filter((task) => !(task.dependsOn ?? []).length).length > 1 ? " · 可并行" : ""}
            </div>
            {col.nodes.map((task) => {
              const bad = nodeAlert(task, tasks, cycle);
              const missing = (task.dependsOn ?? []).filter((dep) => !tasks.some((item) => item.id === dep));
              return (
                <button
                  type="button"
                  key={task.id}
                  className={`dag-node${bad ? " bad" : ""}`}
                  onClick={() => onSelect?.(task.id)}
                >
                  <div className="loop-name">{task.title || task.id}</div>
                  <div className="sub">
                    {task.id}
                    {task.assignee ? ` · ${task.assignee}` : ""}
                  </div>
                  {(task.dependsOn ?? []).length ? (
                    <div className="dag-deps">依赖 {(task.dependsOn ?? []).join(", ")}</div>
                  ) : (
                    <div className="dag-deps muted">无前置</div>
                  )}
                  {cycle.has(task.id) ? <div className="err">环</div> : null}
                  {!(task.prompt || "").trim() && ["f4", "f5"].includes((task.stage || "f4").toLowerCase()) ? (
                    <div className="err">缺 prompt</div>
                  ) : null}
                  {missing.length ? <div className="err">缺依赖 {missing.join(", ")}</div> : null}
                  <span className={`badge ${badgeClass(task.status)}${task.status ? ` ${task.status}` : ""}`}>
                    {statusLabel(task.status)}
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      ))}
    </div>
  );
}

function SuperviseChrome({
  task,
  loop,
  onNotice,
}: {
  task: Task;
  loop: Loop;
  onNotice: (msg: string | null) => void;
}) {
  const actions = superviseTaskActions(task, loop);
  const [workerId, setWorkerId] = useState(actions.suggestedWorkerId);
  useEffect(() => {
    setWorkerId(actions.suggestedWorkerId);
  }, [task.id, actions.suggestedWorkerId]);

  return (
    <>
      <span className={`badge ${badgeClass(task.status)}${task.status ? ` ${task.status}` : ""}`}>
        {statusLabel(task.status)}
      </span>
      {task.lastEvent ? (
        <span className="muted chrome-gap" title={task.lastEvent}>
          {task.lastEvent}
        </span>
      ) : null}
      {actions.resume ? (
        <button
          type="button"
          className="btn small"
          onClick={() => {
            onNotice(null);
            void postJson("/api/continue", { taskId: task.id, prompt: "继续" }).catch((err) =>
              onNotice(err instanceof Error ? err.message : "续跑失败"),
            );
          }}
        >
          续跑
        </button>
      ) : null}
      {actions.rebind ? (
        <>
          <input
            aria-label="workerId"
            className="supervise-bind-input"
            value={workerId}
            placeholder="workerId"
            onChange={(e) => setWorkerId(e.target.value)}
          />
          <button
            type="button"
            className="btn small"
            onClick={() => {
              const id = workerId.trim();
              if (id && id === loop.mainWorkerId) {
                onNotice("不能绑定主 session");
                return;
              }
              onNotice(null);
              void postJson("/api/bind", { taskId: task.id, workerId: id }).catch((err) =>
                onNotice(err instanceof Error ? err.message : "重绑失败"),
              );
            }}
          >
            重绑
          </button>
        </>
      ) : null}
    </>
  );
}

function OpenCursorButton({
  loop,
  task,
  path,
  line,
  onNotice,
}: {
  loop: Loop;
  task?: Task;
  path?: string;
  line?: number;
  onNotice: (msg: string | null) => void;
}) {
  const target = task ?? loop.tasks?.[0];
  return (
    <button
      className="btn small"
      disabled={!target}
      onClick={async () => {
        onNotice(null);
        try {
          await openInCursor({
            ...(target ? { taskId: target.id } : {}),
            ...(path ? { path } : {}),
            ...(line != null ? { line } : {}),
          });
        } catch (err) {
          onNotice(err instanceof Error ? err.message : "打开失败");
        }
      }}
    >
      在 Cursor 打开
    </button>
  );
}
