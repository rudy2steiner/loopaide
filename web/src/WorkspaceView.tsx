import { DiffEditor, Editor, type OnMount } from "@monaco-editor/react";
import "./monacoSetup";
import { useCallback, useEffect, useRef, useState, type MouseEvent, type ReactNode } from "react";
import {
  getChangeFile,
  getChanges,
  getWorkspaceFile,
  listWorkspace,
  mutateWorkspace,
  searchWorkspace,
  type ChangeFile,
  type WorkspaceEntry,
} from "./api";
import { citeEditorToken, citeSurface } from "./cite";
import { FileIcon } from "./FileIcon";
import { gitLetter, splitChanges } from "./gitChanges";
import { useResizableTree } from "./resizableTree";
import { ancestorDirs, joinPath, parentDir, pickDefaultFile, treeMenuItems, validFileName, workspaceCopyPaths, workspaceRelPath } from "./workspaceFiles";
import { showsGitDiff, type WorkspacePane } from "./workspacePane";

const MAX_CHARS = 200_000;

const LANG: Record<string, string> = {
  ts: "typescript",
  tsx: "typescript",
  js: "javascript",
  jsx: "javascript",
  mjs: "javascript",
  cjs: "javascript",
  java: "java",
  md: "markdown",
  py: "python",
  json: "json",
  css: "css",
  scss: "scss",
  less: "less",
  html: "html",
  htm: "html",
  yml: "yaml",
  yaml: "yaml",
  xml: "xml",
  sh: "shell",
  bash: "shell",
  zsh: "shell",
  rs: "rust",
  go: "go",
  kt: "kotlin",
  kts: "kotlin",
  sql: "sql",
  gradle: "java",
  properties: "ini",
  ini: "ini",
  toml: "ini",
  c: "c",
  h: "c",
  cpp: "cpp",
  cc: "cpp",
  hpp: "cpp",
  cs: "csharp",
  rb: "ruby",
  php: "php",
  swift: "swift",
};

function langOf(path: string): string {
  const base = path.split("/").pop()?.toLowerCase() || "";
  if (base === "dockerfile" || base.startsWith("dockerfile.")) return "dockerfile";
  if (base === "makefile" || base === "gnumakefile") return "makefile";
  const ext = base.includes(".") ? base.split(".").pop() || "" : "";
  return LANG[ext] || "plaintext";
}

function editorCite(
  editor: {
    getSelection: () => { isEmpty(): boolean; startLineNumber: number; endLineNumber: number } | null;
    getPosition: () => { lineNumber: number } | null;
  },
  path: string | undefined,
): string | null {
  if (!path) return null;
  const sel = editor.getSelection();
  return citeEditorToken(
    path,
    sel ? { startLine: sel.startLineNumber, endLine: sel.endLineNumber, empty: sel.isEmpty() } : null,
    editor.getPosition()?.lineNumber ?? null,
  );
}

function baseName(path: string): string {
  return path.split("/").filter(Boolean).pop() || path || "/";
}

export function WorkspaceView({
  taskId,
  cwd,
  sessionId,
  path,
  pane = "files",
  onPane,
  onPath,
  onCite,
  onCiteTerm,
  onFocusChat,
  onCursor,
  below,
  onOpenTerminal,
  termOpen = false,
}: {
  taskId?: string | null;
  cwd?: string | null;
  sessionId?: string | null;
  path: string;
  pane?: WorkspacePane;
  onPane?: (pane: WorkspacePane) => void;
  onPath: (path: string) => void;
  onCite: (token: string) => void;
  onCiteTerm?: (text: string) => void;
  onFocusChat: () => void;
  onCursor?: (path: string, line?: number) => void;
  below?: ReactNode;
  onOpenTerminal?: (dir: string) => void;
  termOpen?: boolean;
}) {
  const git = showsGitDiff(pane);
  const scope = { taskId, cwd, sessionId };
  const scoped = Boolean(taskId || cwd || sessionId);
  const treeResize = useResizableTree();
  const [current, setCurrent] = useState(path);
  const [gitFile, setGitFile] = useState("");
  const [text, setText] = useState("");
  const [original, setOriginal] = useState("");
  const [note, setNote] = useState("");
  const [truncated, setTruncated] = useState(false);
  const [changeFiles, setChangeFiles] = useState<ChangeFile[]>([]);
  const [changeMessage, setChangeMessage] = useState<string>();
  const active = git ? gitFile : current;
  const currentRef = useRef(active);
  currentRef.current = active;
  const loadGen = useRef(0);
  const skipSave = useRef(false);
  const saveTimer = useRef<number | null>(null);
  const editorRef = useRef<Parameters<OnMount>[0] | null>(null);
  const monacoRef = useRef<Parameters<OnMount>[1] | null>(null);
  const onCiteTermRef = useRef(onCiteTerm);
  onCiteTermRef.current = onCiteTerm;
  const termOpenRef = useRef(termOpen);
  termOpenRef.current = termOpen;
  const writable = !!active && !truncated && !note.startsWith("无法");

  useEffect(() => {
    if (git) return;
    if (path) setCurrent(workspaceRelPath(cwd, path));
  }, [path, git, cwd]);

  useEffect(() => {
    if (!git) setGitFile("");
  }, [git]);

  useEffect(() => {
    const model = editorRef.current?.getModel();
    const api = monacoRef.current;
    if (!model || !api) return;
    api.editor.setModelLanguage(model, langOf(active || "txt"));
  }, [active]);

  const refreshChanges = useCallback(() => {
    if (!scoped) {
      setChangeFiles([]);
      setChangeMessage(undefined);
      return;
    }
    void getChanges(scope)
      .then((next) => {
        setChangeFiles(next.files);
        setChangeMessage(next.message);
      })
      .catch(() => {
        setChangeFiles([]);
        setChangeMessage(undefined);
      });
  }, [scoped, taskId, cwd, sessionId]);

  useEffect(() => {
    refreshChanges();
    if (!scoped) return;
    const timer = window.setInterval(refreshChanges, 2500);
    return () => window.clearInterval(timer);
  }, [refreshChanges, scoped]);

  useEffect(() => {
    const onKey = (ev: KeyboardEvent) => {
      if (!(ev.metaKey || ev.ctrlKey) || ev.shiftKey || ev.key.toLowerCase() !== "p") return;
      ev.preventDefault();
      onPane?.("search");
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onPane]);

  function openFile(next: string) {
    if (git) setGitFile(next);
    else setCurrent(next);
    onPath(next);
    onCursor?.(next);
  }

  useEffect(() => {
    if (saveTimer.current) window.clearTimeout(saveTimer.current);
    if (!active) {
      setText("");
      setOriginal("");
      setTruncated(false);
      setNote(
        git
          ? "点左侧改动看 diff。"
          : pane === "search"
            ? "输入关键字搜索文件。⌘P 打开搜索。"
            : "点目录展开，点文件看正文。⌘S 保存，⌘L 引用到 Chat（终端打开时引用到终端）。",
      );
      return;
    }
    let cancelled = false;
    const gen = ++loadGen.current;
    void (async () => {
      try {
        if (git && scoped) {
          const next = await getChangeFile(taskId || "", active, { cwd, sessionId });
          if (cancelled || gen !== loadGen.current) return;
          setOriginal(next.original);
          setText(next.modified.length > MAX_CHARS ? next.modified.slice(0, MAX_CHARS) : next.modified);
          setTruncated(next.truncated);
          setNote(next.truncated ? "文件过大，已截断为只读预览。" : "");
          skipSave.current = true;
          return;
        }
        const next = await getWorkspaceFile(current, scope);
        if (cancelled || gen !== loadGen.current) return;
        setOriginal("");
        setText(next.text.length > MAX_CHARS ? next.text.slice(0, MAX_CHARS) : next.text);
        setTruncated(next.truncated);
        setNote(next.truncated ? "文件过大，已截断为只读预览。" : "");
        skipSave.current = true;
      } catch (err) {
        if (cancelled || gen !== loadGen.current) return;
        setText("");
        setOriginal("");
        setTruncated(false);
        setNote(err instanceof Error ? err.message : "无法读取文件");
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [active, taskId, cwd, sessionId, git, pane]);

  async function persist(pathToSave: string, value: string, gen: number) {
    if (gen !== loadGen.current || !pathToSave) return;
    try {
      await mutateWorkspace({ op: "write", path: pathToSave, text: value, taskId, cwd, sessionId });
      if (gen === loadGen.current) setNote("");
      refreshChanges();
    } catch (err) {
      if (gen === loadGen.current) setNote(err instanceof Error ? err.message : "保存失败");
    }
  }

  function scheduleSave(value: string) {
    const file = currentRef.current;
    const gen = loadGen.current;
    if (!file || truncated) return;
    if (saveTimer.current) window.clearTimeout(saveTimer.current);
    saveTimer.current = window.setTimeout(() => void persist(file, value, gen), 500);
  }

  function bindEditorActions(
    editor: Parameters<OnMount>[0],
    monaco: Parameters<OnMount>[1],
  ) {
    const citeTerm = () => {
      const token = editorCite(editor, currentRef.current);
      if (!token) return;
      void navigator.clipboard.writeText(token).catch(() => undefined);
      onCiteTermRef.current?.(token);
    };
    const citeChat = () => {
      const token = editorCite(editor, currentRef.current);
      if (!token) {
        onFocusChat();
        return;
      }
      onCite(token);
      onFocusChat();
    };
    editor.addAction({
      id: "loopaide-cite",
      label: "引用到 Chat",
      contextMenuGroupId: "9_cutcopypaste",
      contextMenuOrder: 1.5,
      run: citeChat,
    });
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyL, () => {
      if (citeSurface(termOpenRef.current) === "term") citeTerm();
      else citeChat();
    });
    editor.addAction({
      id: "loopaide-cite-term",
      label: "引用到终端",
      contextMenuGroupId: "9_cutcopypaste",
      contextMenuOrder: 1.6,
      run: citeTerm,
    });
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyMod.Shift | monaco.KeyCode.KeyL, citeTerm);
    editor.addAction({
      id: "loopaide-save",
      label: "保存",
      keybindings: [monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS],
      run: () => {
        if (saveTimer.current) window.clearTimeout(saveTimer.current);
        void persist(currentRef.current, editor.getValue(), loadGen.current);
      },
    });
    editor.onDidChangeCursorPosition((e) => {
      const file = currentRef.current;
      if (file) onCursor?.(file, e.position.lineNumber);
    });
  }

  const onMount: OnMount = (editor, monaco) => {
    editorRef.current = editor;
    monacoRef.current = monaco;
    const model = editor.getModel();
    if (model) monaco.editor.setModelLanguage(model, langOf(currentRef.current || "txt"));
    editor.updateOptions({
      readOnly: false,
      minimap: { enabled: false },
      folding: true,
      contextmenu: true,
      links: true,
      domReadOnly: false,
      quickSuggestions: false,
      suggestOnTriggerCharacters: false,
      wordBasedSuggestions: "off",
      parameterHints: { enabled: false },
      hover: { enabled: false },
      formatOnPaste: false,
      formatOnType: false,
    });
    bindEditorActions(editor, monaco);
  };

  const editorOptions = {
    readOnly: !writable,
    minimap: { enabled: false },
    lineNumbers: "on" as const,
    wordWrap: "on" as const,
    scrollBeyondLastLine: false,
    renderLineHighlight: "line" as const,
    folding: true,
    links: true,
    contextmenu: true,
    quickSuggestions: false,
    suggestOnTriggerCharacters: false,
    parameterHints: { enabled: false },
    hover: { enabled: false },
    formatOnPaste: false,
    formatOnType: false,
    domReadOnly: !writable,
  };

  return (
    <div className="workspace-pane" ref={treeResize.paneRef} style={treeResize.style}>
      <div className="workspace-tree">
      {git ? (
        <div className="workspace-files">
          <div className="tree-head">
            <div className="workspace-cwd">更改</div>
            <div className="tree-toolbar">
              <button type="button" data-tip="刷新" aria-label="刷新" onClick={refreshChanges}>
                ↻
              </button>
            </div>
          </div>
          <ChangesPanel files={changeFiles} message={changeMessage} selected={gitFile} onOpen={openFile} />
        </div>
      ) : pane === "search" ? (
        <SearchPanel taskId={taskId} cwd={cwd} sessionId={sessionId} selected={current} onOpen={openFile} />
      ) : (
      <FileTree
        taskId={taskId}
        workspaceCwd={cwd}
        sessionId={sessionId}
        selected={current}
        onOpenFile={openFile}
        onOpenTerminal={onOpenTerminal}
        onDeleted={(removed) => {
          if (current === removed || current.startsWith(removed + "/")) {
            setCurrent("");
            onPath("");
            setText("");
          }
        }}
        onRenamed={(from, to) => {
          if (current === from) openFile(to);
          else if (current.startsWith(from + "/")) openFile(to + current.slice(from.length));
        }}
      />
      )}
      <div className="tree-resizer" {...treeResize.separatorProps} />
      </div>
      <div className="editor-column">
        <div className="monaco-host">
          {note ? <div className="muted workspace-note">{note}</div> : null}
          {git && gitFile ? (
            <DiffEditor
              height="100%"
              theme="vs"
              language={langOf(gitFile || "txt")}
              original={original}
              modified={text}
              options={{
                ...editorOptions,
                originalEditable: false,
                renderSideBySide: true,
              }}
              onMount={(editor, monaco) => {
                monacoRef.current = monaco;
                const modified = editor.getModifiedEditor();
                bindEditorActions(modified, monaco);
                modified.onDidChangeModelContent(() => {
                  const next = modified.getValue();
                  setText(next);
                  if (skipSave.current) {
                    skipSave.current = false;
                    return;
                  }
                  scheduleSave(next);
                });
              }}
            />
          ) : git ? null : (
          <Editor
            height="100%"
            theme="vs"
            language={langOf(current || "txt")}
            path={current || "untitled.txt"}
            value={text}
            options={editorOptions}
            onChange={(value) => {
              const next = value ?? "";
              setText(next);
              if (skipSave.current) {
                skipSave.current = false;
                return;
              }
              scheduleSave(next);
            }}
            onMount={onMount}
          />
          )}
        </div>
        {below}
      </div>
    </div>
  );
}

function FileTree({
  taskId,
  workspaceCwd,
  sessionId,
  selected,
  onOpenFile,
  onOpenTerminal,
  onDeleted,
  onRenamed,
}: {
  taskId?: string | null;
  workspaceCwd?: string | null;
  sessionId?: string | null;
  selected: string;
  onOpenFile: (path: string) => void;
  onOpenTerminal?: (dir: string) => void;
  onDeleted: (path: string) => void;
  onRenamed: (from: string, to: string) => void;
}) {
  const scope = { taskId, cwd: workspaceCwd, sessionId };
  const [cwd, setCwd] = useState("");
  const [kids, setKids] = useState<Record<string, WorkspaceEntry[]>>({});
  const [open, setOpen] = useState<Set<string>>(() => new Set([""]));
  const [err, setErr] = useState<string | null>(null);
  const [focus, setFocus] = useState("");
  const [draft, setDraft] = useState<{ parent: string; dir: boolean; name: string } | null>(null);
  const [renaming, setRenaming] = useState<{ path: string; name: string } | null>(null);
  const [menu, setMenu] = useState<{ x: number; y: number; path: string; dir: boolean } | null>(null);
  const [located, setLocated] = useState("");
  const [pendingLocate, setPendingLocate] = useState("");
  const treeRef = useRef<HTMLDivElement | null>(null);
  const selectedRef = useRef(selected);
  selectedRef.current = selected;

  async function loadDir(dir: string) {
    const listed = await listWorkspace(dir, scope);
    setCwd(listed.cwd);
    setKids((prev) => ({ ...prev, [dir]: listed.entries }));
    return listed;
  }

  useEffect(() => {
    let cancelled = false;
    setKids({});
    setOpen(new Set([""]));
    setErr(null);
    void listWorkspace("", scope)
      .then((listed) => {
        if (cancelled) return;
        setCwd(listed.cwd);
        setKids({ "": listed.entries });
        const next = pickDefaultFile(listed.entries, selectedRef.current);
        if (next) onOpenFile(next);
      })
      .catch((e) => {
        if (!cancelled) setErr(e instanceof Error ? e.message : "无法列出工作区");
      });
    return () => {
      cancelled = true;
    };
  }, [taskId, workspaceCwd, sessionId]);

  useEffect(() => {
    if (!menu) return;
    const close = () => setMenu(null);
    const timer = window.setTimeout(() => window.addEventListener("click", close), 0);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener("click", close);
    };
  }, [menu]);

  useEffect(() => {
    if (!pendingLocate) return;
    const row = treeRef.current?.querySelector(`[data-tree-path="${CSS.escape(pendingLocate)}"]`);
    if (!row) return;
    row.scrollIntoView({ block: "center" });
    setLocated(pendingLocate);
    setPendingLocate("");
    const timer = window.setTimeout(() => setLocated((cur) => (cur === pendingLocate ? "" : cur)), 1200);
    return () => window.clearTimeout(timer);
  }, [pendingLocate, open, kids]);

  async function toggleDir(dir: string) {
    const next = new Set(open);
    if (next.has(dir)) {
      next.delete(dir);
      setOpen(next);
      return;
    }
    next.add(dir);
    setOpen(next);
    if (kids[dir]) return;
    try {
      await loadDir(dir);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法列出目录");
    }
  }

  async function expandAll() {
    const nextKids: Record<string, WorkspaceEntry[]> = { ...kids };
    const nextOpen = new Set<string>([""]);
    const queue = [""];
    const seen = new Set<string>();
    try {
      while (queue.length) {
        const dir = queue.shift()!;
        if (seen.has(dir)) continue;
        seen.add(dir);
        nextOpen.add(dir);
        let entries = nextKids[dir];
        if (!entries) {
          const listed = await listWorkspace(dir, scope);
          setCwd(listed.cwd);
          entries = listed.entries;
          nextKids[dir] = entries;
        }
        for (const item of entries) {
          if (item.dir) queue.push(item.path);
        }
      }
      setKids(nextKids);
      setOpen(nextOpen);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法展开目录");
    }
  }

  async function revealSelected() {
    const path = selected || focus;
    if (!path) {
      setErr("没有选中文件");
      return;
    }
    const dirs = ancestorDirs(path);
    try {
      const nextKids: Record<string, WorkspaceEntry[]> = { ...kids };
      for (const dir of dirs) {
        if (!nextKids[dir]) {
          const listed = await listWorkspace(dir, scope);
          setCwd(listed.cwd);
          nextKids[dir] = listed.entries;
        }
      }
      setKids(nextKids);
      setOpen((prev) => {
        const next = new Set(prev);
        for (const dir of dirs) next.add(dir);
        return next;
      });
      setFocus(path);
      setPendingLocate(path);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法定位文件");
    }
  }

  function anchorDir(path = focus || selected): string {
    if (!path) return "";
    const inKids = Object.values(kids).flat().find((item) => item.path === path);
    if (inKids?.dir) return path;
    return parentDir(path);
  }

  function startCreate(dir: boolean, parent = anchorDir()) {
    setMenu(null);
    setDraft({ parent, dir, name: "" });
    setOpen((prev) => new Set(prev).add(parent));
    if (!kids[parent]) void loadDir(parent).catch(() => undefined);
  }

  async function submitDraft() {
    if (!draft) return;
    const name = draft.name.trim();
    if (!validFileName(name)) {
      setErr("文件名不合法");
      return;
    }
    const path = joinPath(draft.parent, name);
    try {
      await mutateWorkspace({ op: draft.dir ? "mkdir" : "create", path, ...scope });
      setDraft(null);
      await loadDir(draft.parent);
      setOpen((prev) => new Set(prev).add(draft.parent));
      if (!draft.dir) onOpenFile(path);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法创建");
    }
  }

  async function submitRename() {
    if (!renaming) return;
    const name = renaming.name.trim();
    if (!validFileName(name) || name === baseName(renaming.path)) {
      setRenaming(null);
      return;
    }
    const to = joinPath(parentDir(renaming.path), name);
    try {
      await mutateWorkspace({ op: "rename", path: renaming.path, to, ...scope });
      const parent = parentDir(renaming.path);
      setRenaming(null);
      await loadDir(parent);
      onRenamed(renaming.path, to);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法重命名");
    }
  }

  async function remove(path: string) {
    if (!window.confirm(`删除 ${path}？`)) return;
    try {
      await mutateWorkspace({ op: "delete", path, ...scope });
      await loadDir(parentDir(path));
      onDeleted(path);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "无法删除");
    }
  }

  function onContext(ev: MouseEvent, path: string, dir: boolean) {
    ev.preventDefault();
    ev.stopPropagation();
    setFocus(path);
    setMenu({ x: ev.clientX, y: ev.clientY, path, dir });
  }

  function rows(dir: string, depth: number): ReactNode {
    const items = kids[dir] || [];
    const extra =
      draft && draft.parent === dir ? (
        <li key="draft">
          <span className="file-tree-row" style={{ paddingLeft: 8 + depth * 12 }}>
            <span className="twist" />
            <FileIcon path={draft.name || (draft.dir ? "folder" : "file")} dir={draft.dir} />
            <input
              className="tree-input"
              autoFocus
              placeholder={draft.dir ? "新文件夹" : "新文件"}
              value={draft.name}
              onChange={(e) => setDraft({ ...draft, name: e.target.value })}
              onBlur={() => {
                if (!draft.name.trim()) setDraft(null);
                else void submitDraft();
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") void submitDraft();
                if (e.key === "Escape") setDraft(null);
              }}
            />
          </span>
        </li>
      ) : null;
    return (
      <>
        {items.map((item) => {
          const name = item.name || baseName(item.path);
          const active = item.path === selected || item.path === focus;
          if (item.dir) {
            const expanded = open.has(item.path);
            return (
              <li key={item.path}>
                <button
                  type="button"
                  className={`file-tree-row${active ? " active" : ""}${located === item.path ? " located" : ""}`}
                  data-tree-path={item.path}
                  style={{ paddingLeft: 8 + depth * 12 }}
                  title={item.path}
                  onClick={() => {
                    setFocus(item.path);
                    void toggleDir(item.path);
                  }}
                  onContextMenu={(ev) => onContext(ev, item.path, true)}
                >
                  <span className="twist">{expanded ? "▾" : "▸"}</span>
                  <FileIcon path={name} dir open={expanded} />
                  {renaming?.path === item.path ? (
                    <input
                      className="tree-input"
                      autoFocus
                      value={renaming.name}
                      onChange={(e) => setRenaming({ ...renaming, name: e.target.value })}
                      onBlur={() => void submitRename()}
                      onClick={(e) => e.stopPropagation()}
                      onKeyDown={(e) => {
                        e.stopPropagation();
                        if (e.key === "Enter") void submitRename();
                        if (e.key === "Escape") setRenaming(null);
                      }}
                    />
                  ) : (
                    <span className="file-name">{name}</span>
                  )}
                </button>
                {expanded ? <ul className="files">{rows(item.path, depth + 1)}</ul> : null}
              </li>
            );
          }
          return (
            <li key={item.path}>
              <button
                type="button"
                className={`file-tree-row${item.path === selected ? " active" : ""}${located === item.path ? " located" : ""}`}
                data-tree-path={item.path}
                style={{ paddingLeft: 8 + depth * 12 }}
                title={item.path}
                onClick={() => {
                  setFocus(item.path);
                  onOpenFile(item.path);
                }}
                onContextMenu={(ev) => onContext(ev, item.path, false)}
              >
                <span className="twist" />
                <FileIcon path={renaming?.path === item.path ? renaming.name : name} />
                {renaming?.path === item.path ? (
                  <input
                    className="tree-input"
                    autoFocus
                    value={renaming.name}
                    onChange={(e) => setRenaming({ ...renaming, name: e.target.value })}
                    onBlur={() => void submitRename()}
                    onClick={(e) => e.stopPropagation()}
                    onKeyDown={(e) => {
                      e.stopPropagation();
                      if (e.key === "Enter") void submitRename();
                      if (e.key === "Escape") setRenaming(null);
                    }}
                  />
                ) : (
                  <span className="file-name">{name}</span>
                )}
              </button>
            </li>
          );
        })}
        {extra}
      </>
    );
  }

  const copies = menu ? workspaceCopyPaths(cwd, menu.path) : { abs: "", rel: "" };
  const rootOpen = open.has("");
  const rootName = baseName(cwd);

  function runMenu(id: string) {
    if (!menu) return;
    if (id === "new-file") startCreate(false, menu.path);
    else if (id === "new-folder") startCreate(true, menu.path);
    else if (id === "rename") {
      setRenaming({ path: menu.path, name: baseName(menu.path) });
      setMenu(null);
    } else if (id === "delete") {
      setMenu(null);
      void remove(menu.path);
    } else if (id === "terminal") {
      onOpenTerminal?.(menu.dir ? menu.path : parentDir(menu.path));
      setMenu(null);
    } else if (id === "reveal") {
      void mutateWorkspace({ op: "reveal", path: menu.path, ...scope }).catch((e) =>
        setErr(e instanceof Error ? e.message : "无法打开"),
      );
      setMenu(null);
    } else if (id === "copy-abs") {
      void navigator.clipboard.writeText(copies.abs);
      setMenu(null);
    } else if (id === "copy-rel") {
      void navigator.clipboard.writeText(copies.rel);
      setMenu(null);
    }
  }

  return (
    <div className="workspace-files" ref={treeRef}>
      <div
        className="tree-head"
        onContextMenu={(ev) => {
          const el = ev.target instanceof Element ? ev.target : (ev.target as Node).parentElement;
          if (el?.closest(".tree-toolbar")) return;
          onContext(ev, "", true);
        }}
      >
        <button
          type="button"
          className="file-tree-row workspace-cwd"
          data-tree-path=""
          title={cwd}
          aria-expanded={rootOpen}
          aria-label={rootName}
          onClick={() => void toggleDir("")}
        >
          <span className="twist">{rootOpen ? "▾" : "▸"}</span>
          <FileIcon path={rootName || "folder"} dir open={rootOpen} />
          <span className="file-name">{rootName}</span>
        </button>
        <div className="tree-toolbar">
          <button
            type="button"
            data-tip="刷新"
            aria-label="刷新"
            onClick={() =>
              void Promise.all([...new Set(["", ...open])].map((dir) => loadDir(dir))).catch((e) =>
                setErr(e instanceof Error ? e.message : "刷新失败"),
              )
            }
          >
            ↻
          </button>
          <button type="button" data-tip="全部展开" aria-label="全部展开" onClick={() => void expandAll()}>
            ⊞
          </button>
          <button type="button" data-tip="全部折叠" aria-label="全部折叠" onClick={() => setOpen(new Set([""]))}>
            ⊟
          </button>
          <button type="button" data-tip="定位到当前文件" aria-label="定位到当前文件" onClick={() => void revealSelected()}>
            ⌖
          </button>
        </div>
      </div>
      {err ? <p className="muted">{err}</p> : null}
      {rootOpen ? <ul className="files">{rows("", 1)}</ul> : null}
      {menu ? (
        <div className="tree-menu" style={{ left: menu.x, top: menu.y }} onClick={(e) => e.stopPropagation()}>
          {treeMenuItems(menu.path, menu.dir).map((item) => (
            <button key={item.id} type="button" onClick={() => runMenu(item.id)}>
              {item.label}
            </button>
          ))}
        </div>
      ) : null}
    </div>
  );
}

function SearchPanel({
  taskId,
  cwd,
  sessionId,
  selected,
  onOpen,
}: {
  taskId?: string | null;
  cwd?: string | null;
  sessionId?: string | null;
  selected: string;
  onOpen: (path: string) => void;
}) {
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<WorkspaceEntry[]>([]);
  const [hitIndex, setHitIndex] = useState(0);
  const [searching, setSearching] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const searchRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    searchRef.current?.focus();
    searchRef.current?.select();
  }, []);

  useEffect(() => {
    const onKey = (ev: KeyboardEvent) => {
      if (!(ev.metaKey || ev.ctrlKey) || ev.shiftKey || ev.key.toLowerCase() !== "p") return;
      ev.preventDefault();
      searchRef.current?.focus();
      searchRef.current?.select();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  useEffect(() => {
    const q = query.trim();
    if (!q) {
      setHits([]);
      setSearching(false);
      return;
    }
    let cancelled = false;
    setSearching(true);
    const timer = window.setTimeout(() => {
      void searchWorkspace(q, { taskId, cwd, sessionId })
        .then((listed) => {
          if (cancelled) return;
          setErr(null);
          setHits(listed.entries);
          setHitIndex(0);
          setSearching(false);
        })
        .catch((e) => {
          if (cancelled) return;
          setSearching(false);
          setErr(e instanceof Error ? e.message : "搜索失败");
        });
    }, 180);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [query, taskId, cwd, sessionId]);

  return (
    <div className="workspace-files">
      <div className="tree-head">
        <div className="workspace-cwd">搜索</div>
      </div>
      <input
        ref={searchRef}
        className="tree-search"
        placeholder="搜索文件"
        value={query}
        aria-label="搜索文件"
        onChange={(e) => setQuery(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === "Escape") {
            if (query) setQuery("");
            else (e.target as HTMLInputElement).blur();
            return;
          }
          if (!hits.length) return;
          if (e.key === "ArrowDown") {
            e.preventDefault();
            setHitIndex((i) => (i + 1) % hits.length);
          } else if (e.key === "ArrowUp") {
            e.preventDefault();
            setHitIndex((i) => (i - 1 + hits.length) % hits.length);
          } else if (e.key === "Enter") {
            e.preventDefault();
            const hit = hits[hitIndex] || hits[0];
            if (hit) onOpen(hit.path);
          }
        }}
      />
      {err ? <p className="muted">{err}</p> : null}
      <ul className="files search-hits">
        {!query.trim() ? <li className="muted search-status">输入关键字搜索文件</li> : null}
        {query.trim() && searching ? <li className="muted search-status">搜索中…</li> : null}
        {query.trim() && !searching && hits.length === 0 ? (
          <li className="muted search-status">没有匹配的文件</li>
        ) : null}
        {hits.map((item, index) => {
          const name = item.name || baseName(item.path);
          const dir = parentDir(item.path);
          return (
            <li key={item.path}>
              <button
                type="button"
                className={`file-tree-row${item.path === selected || index === hitIndex ? " active" : ""}`}
                title={item.path}
                onClick={() => {
                  setHitIndex(index);
                  onOpen(item.path);
                }}
              >
                <FileIcon path={name} />
                <span className="file-name">{name}</span>
                {dir ? <span className="file-dir">{dir}</span> : null}
              </button>
            </li>
          );
        })}
      </ul>
    </div>
  );
}

function ChangesPanel({
  files,
  message,
  selected,
  onOpen,
}: {
  files: ChangeFile[];
  message?: string;
  selected: string;
  onOpen: (path: string) => void;
}) {
  const { staged, unstaged } = splitChanges(files);
  if (!files.length && !message) return null;
  if (message && !files.length) {
    return <p className="muted changes-empty">{message}</p>;
  }
  return (
    <div className="changes-section">
      <ChangeGroup title="已暂存" files={staged} selected={selected} onOpen={onOpen} />
      <ChangeGroup title="更改" files={unstaged} selected={selected} onOpen={onOpen} />
    </div>
  );
}

function ChangeGroup({
  title,
  files,
  selected,
  onOpen,
}: {
  title: string;
  files: ChangeFile[];
  selected: string;
  onOpen: (path: string) => void;
}) {
  if (!files.length) return null;
  return (
    <div>
      <div className="changes-head">
        {title}
        <em>{files.length}</em>
      </div>
      <ul className="files">
        {files.map((file) => {
          const letter = gitLetter(file.status);
          const dir = parentDir(file.path);
          return (
            <li key={`${title}:${file.path}`}>
              <button
                type="button"
                className={`file-tree-row${file.path === selected ? " active" : ""}`}
                title={file.path}
                onClick={() => onOpen(file.path)}
              >
                <FileIcon path={file.path} />
                <span className="file-name">{baseName(file.path)}</span>
                {dir ? <span className="file-dir">{dir}</span> : null}
                <span className={`git-letter git-letter-${letter}`}>{letter}</span>
              </button>
            </li>
          );
        })}
      </ul>
    </div>
  );
}
