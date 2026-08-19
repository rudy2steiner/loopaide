import { useEffect, useState, type MouseEvent as ReactMouseEvent, type ReactNode } from "react";

export type SidebarPage = "chat" | "loops" | "dashboard";

export type SidebarSession = {
  id: string;
  title: string;
  activity: string;
  blocked: boolean;
  cwd?: string;
};

export type SidebarWorkspaceGroup = {
  cwd: string;
  name: string;
  sessions: SidebarSession[];
};


const PINNED_WORKSPACES_KEY = "loopaide.pinned-workspaces";

export function sortWorkspaceGroups(groups: SidebarWorkspaceGroup[], pinned: string[]): SidebarWorkspaceGroup[] {
  const order = new Map(pinned.map((cwd, index) => [cwd, index]));
  return [...groups].sort((a, b) => {
    const ap = order.get(a.cwd);
    const bp = order.get(b.cwd);
    if (ap === undefined && bp === undefined) return 0;
    if (ap === undefined) return 1;
    if (bp === undefined) return -1;
    return ap - bp;
  });
}

export function readPinnedWorkspaces(): string[] {
  if (typeof window === "undefined") return [];
  try {
    const value = JSON.parse(window.localStorage.getItem(PINNED_WORKSPACES_KEY) || "[]");
    return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : [];
  } catch {
    return [];
  }
}

export function writePinnedWorkspaces(cwds: string[]): void {
  if (typeof window === "undefined") return;
  try {
    window.localStorage.setItem(PINNED_WORKSPACES_KEY, JSON.stringify(cwds));
  } catch {
    // Storage can be unavailable in private browsing; pinning still works for this render.
  }
}

export function workspaceName(cwd: string): string {
  const parts = cwd.replace(/\\/g, "/").split("/").filter(Boolean);
  return parts[parts.length - 1] || cwd;
}

export function groupWorkspaces(sessions: SidebarSession[]): {
  chats: SidebarSession[];
  workspaces: SidebarWorkspaceGroup[];
} {
  const chats: SidebarSession[] = [];
  const byCwd = new Map<string, SidebarSession[]>();
  for (const session of sessions) {
    const cwd = session.cwd?.trim() || "";
    if (!cwd) {
      chats.push(session);
      continue;
    }
    const list = byCwd.get(cwd) ?? [];
    list.push(session);
    byCwd.set(cwd, list);
  }
  return {
    chats,
    workspaces: [...byCwd.entries()].map(([cwd, items]) => ({
      cwd,
      name: workspaceName(cwd),
      sessions: items,
    })),
  };
}

const NAV: { page: SidebarPage; label: string; icon: "chat" | "loop" | "dash" }[] = [
  { page: "chat", label: "聊天", icon: "chat" },
  { page: "loops", label: "循环", icon: "loop" },
  { page: "dashboard", label: "总览", icon: "dash" },
];

function NavIcon({ kind }: { kind: "chat" | "loop" | "dash" }) {
  if (kind === "loop") {
    return (
      <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
        <path strokeLinecap="round" strokeLinejoin="round" d="M5 8.5V5h3.5M19 15.5V19h-3.5M6.2 14.5a6.5 6.5 0 0011.9 1M17.8 9.5a6.5 6.5 0 00-11.9-1" />
      </svg>
    );
  }
  if (kind === "dash") {
    return (
      <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
        <path strokeLinecap="round" strokeLinejoin="round" d="M4 10.5 12 4l8 6.5V19a1 1 0 0 1-1 1h-4v-5h-6v5H5a1 1 0 0 1-1-1z" />
      </svg>
    );
  }
  return (
    <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
      <path
        strokeLinecap="round"
        strokeLinejoin="round"
        d="M7.5 18.5 4 20l1.5-3.4A7.5 7.5 0 1 1 7.5 18.5Z"
      />
    </svg>
  );
}

function WorkspaceIcon() {
  return (
    <svg className="workspace-section-icon" width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.7" aria-hidden="true">
      <path strokeLinecap="round" strokeLinejoin="round" d="M4 7.5A2.5 2.5 0 0 1 6.5 5H10l2 2h5.5A2.5 2.5 0 0 1 20 9.5v7A2.5 2.5 0 0 1 17.5 19h-11A2.5 2.5 0 0 1 4 16.5z" />
      <path strokeLinecap="round" d="M8 12h8M8 15h5" />
    </svg>
  );
}

function PinIcon() {
  return (
    <svg className="workspace-pin-icon" width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="m15 4 5 5-3 1-4 4v4l-2 2-2-6-3-3 2-2h4l4-4z" />
      <path d="m5 19 4-4" />
    </svg>
  );
}

export function TaskMenu({
  x,
  y,
  onRename,
  onDelete,
}: {
  x: number;
  y: number;
  onRename: () => void;
  onDelete: () => void;
}) {
  return (
    <div
      className="task-menu"
      style={{ left: x, top: y }}
      onClick={(e) => e.stopPropagation()}
      onContextMenu={(e) => e.preventDefault()}
    >
      <button className="task-menu-item" type="button" onClick={onRename}>
        <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
          <path
            strokeLinecap="round"
            strokeLinejoin="round"
            d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z"
          />
        </svg>
        重命名
      </button>
      <button className="task-menu-item danger" type="button" onClick={onDelete}>
        <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
          <path
            strokeLinecap="round"
            strokeLinejoin="round"
            d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6M1 7h22M9 7V4a1 1 0 011-1h4a1 1 0 011 1v3"
          />
        </svg>
        删除
      </button>
    </div>
  );
}

export function WorkspaceMenu({
  x,
  y,
  pinned,
  onToggle,
  onRemove,
}: {
  x: number;
  y: number;
  pinned: boolean;
  onToggle: () => void;
  onRemove: () => void;
}) {
  return (
    <div className="task-menu workspace-menu" style={{ left: x, top: y }} onClick={(e) => e.stopPropagation()} onContextMenu={(e) => e.preventDefault()}>
      <button className="task-menu-item" type="button" onClick={onToggle}>
        <span className="workspace-menu-pin" aria-hidden="true">{pinned ? "📌" : "☆"}</span>
        {pinned ? "取消置顶" : "置顶工作区"}
      </button>
      <button className="task-menu-item danger" type="button" onClick={onRemove}>
        <svg width="14" height="14" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
          <path strokeLinecap="round" strokeLinejoin="round" d="M6 6h12M9 6V4h6v2m-8 0 1 14h8l1-14M10 10v6m4-6v6" />
        </svg>
        移除工作区
      </button>
    </div>
  );
}

function SessionRow({
  session,
  active,
  nested,
  onSelect,
  onMenu,
}: {
  session: SidebarSession;
  active: boolean;
  nested?: boolean;
  onSelect: (id: string) => void;
  onMenu: (e: ReactMouseEvent, id: string) => void;
}) {
  return (
    <div
      className={`task-item${active ? " active" : ""}${nested ? " nested" : ""}${session.blocked ? " blocked" : ""}`}
      title={session.title}
      role="button"
      tabIndex={0}
      onClick={() => onSelect(session.id)}
      onContextMenu={(e) => onMenu(e, session.id)}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          onSelect(session.id);
        }
      }}
    >
      <svg width="12" height="12" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2" aria-hidden="true">
        <path
          strokeLinecap="round"
          strokeLinejoin="round"
          d="M8 12h.01M12 12h.01M16 12h.01M21 12c0 4.418-4.03 8-9 8a9.863 9.863 0 01-4.255-.949L3 20l1.395-3.72C3.512 15.042 3 13.574 3 12c0-4.418 4.03-8 9-8s9 3.582 9 8z"
        />
      </svg>
      <span className="task-item-text">{session.title}</span>
      {session.blocked || session.activity ? (
        <span className="task-item-status">
          {session.blocked ? <span className="dot yellow" /> : null}
          {session.activity ? <span className="task-item-activity">{session.activity}</span> : null}
        </span>
      ) : null}
      <button
        type="button"
        className="task-item-more"
        aria-label="管理"
        title="管理"
        onClick={(e) => onMenu(e, session.id)}
      >
        <svg width="14" height="14" fill="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="5" cy="12" r="1.7" />
          <circle cx="12" cy="12" r="1.7" />
          <circle cx="19" cy="12" r="1.7" />
        </svg>
      </button>
    </div>
  );
}

export function Sidebar({
  page,
  sessions,
  activeId,
  onNew,
  onNav,
  onSelectSession,
  onRenameSession,
  onDeleteSession,
  onRemoveWorkspace,
}: {
  page: SidebarPage;
  sessions: SidebarSession[];
  activeId?: string;
  onNew: () => void;
  onNav: (page: SidebarPage) => void;
  onSelectSession: (id: string) => void;
  onRenameSession?: (id: string) => void;
  onDeleteSession?: (id: string) => void;
  onRemoveWorkspace?: (cwd: string) => void;
}) {
  const [menu, setMenu] = useState<{ kind: "session" | "workspace"; id: string; x: number; y: number } | null>(null);
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({});
  const [workspacesCollapsed, setWorkspacesCollapsed] = useState(false);
  const [pinnedWorkspaces, setPinnedWorkspaces] = useState<string[]>(readPinnedWorkspaces);
  const { chats, workspaces: groupedWorkspaces } = groupWorkspaces(sessions);
  const workspaces = sortWorkspaceGroups(groupedWorkspaces, pinnedWorkspaces);

  useEffect(() => {
    if (!menu) return;
    const close = () => setMenu(null);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") close();
    };
    window.addEventListener("click", close);
    window.addEventListener("contextmenu", close);
    window.addEventListener("resize", close);
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("click", close);
      window.removeEventListener("contextmenu", close);
      window.removeEventListener("resize", close);
      window.removeEventListener("keydown", onKey);
    };
  }, [menu]);

  const openMenu = (e: ReactMouseEvent, id: string) => {
    e.preventDefault();
    e.stopPropagation();
    const MENU_W = 160;
    const MENU_H = 88;
    const x = Math.min(e.clientX, window.innerWidth - MENU_W - 8);
    const y = Math.min(e.clientY, window.innerHeight - MENU_H - 8);
    setMenu({ kind: "session", id, x, y });
  };

  const openWorkspaceMenuAt = (cwd: string, clientX: number, clientY: number) => {
    const MENU_W = 160;
    const MENU_H = 84;
    const x = Math.min(clientX, window.innerWidth - MENU_W - 8);
    const y = Math.min(clientY, window.innerHeight - MENU_H - 8);
    setMenu({ kind: "workspace", id: cwd, x, y });
  };

  const openWorkspaceMenu = (e: ReactMouseEvent, cwd: string) => {
    e.preventDefault();
    e.stopPropagation();
    openWorkspaceMenuAt(cwd, e.clientX, e.clientY);
  };

  const togglePinned = (cwd: string) => {
    setPinnedWorkspaces((prev) => {
      const next = prev.includes(cwd) ? prev.filter((item) => item !== cwd) : [...prev, cwd];
      writePinnedWorkspaces(next);
      return next;
    });
    setMenu(null);
  };

  const renderWorkspace = (group: SidebarWorkspaceGroup): ReactNode => {
    const open = !collapsed[group.cwd];
    return (
      <div key={group.cwd} className="ws-group">
        <button
          type="button"
          className={`ws-group-toggle${group.sessions.some((item) => item.id === activeId) ? " active" : ""}`}
          title={group.cwd}
          onClick={() => setCollapsed((prev) => ({ ...prev, [group.cwd]: open }))}
          onContextMenu={(e) => openWorkspaceMenu(e, group.cwd)}
        >
          <span className="twist">{open ? "▾" : "▸"}</span>
          <svg width="12" height="12" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2" aria-hidden="true">
            <path strokeLinecap="round" strokeLinejoin="round" d="M3 7h6l2 2h10v10H3V7z" />
          </svg>
          <span className="task-item-text">{group.name}</span>
          {pinnedWorkspaces.includes(group.cwd) ? <span className="workspace-pin" title="已置顶" aria-label="已置顶"><PinIcon /></span> : null}
          <span
            className="ws-group-more"
            role="button"
            tabIndex={0}
            aria-label={pinnedWorkspaces.includes(group.cwd) ? "取消置顶工作区" : "置顶工作区"}
            onClick={(e) => openWorkspaceMenu(e, group.cwd)}
            onKeyDown={(e) => {
              if (e.key === "Enter" || e.key === " ") {
                e.preventDefault();
                e.stopPropagation();
                const rect = e.currentTarget.getBoundingClientRect();
                openWorkspaceMenuAt(group.cwd, rect.right, rect.bottom);
              }
            }}
          >
            ⋯
          </span>
        </button>
        {open
          ? group.sessions.map((session) => (
              <SessionRow
                key={session.id}
                session={session}
                active={session.id === activeId}
                nested
                onSelect={onSelectSession}
                onMenu={openMenu}
              />
            ))
          : null}
      </div>
    );
  };

  const workspaceTree: SidebarWorkspaceGroup[] = [
    ...workspaces,
  ];
  const pinned = workspaceTree.filter((group) => pinnedWorkspaces.includes(group.cwd));
  const unpinned = workspaceTree.filter((group) => !pinnedWorkspaces.includes(group.cwd));

  return (
    <aside className="sidebar">
      <button type="button" className="new-task-btn" onClick={onNew}>
        <svg width="13" height="13" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2.5" aria-hidden="true">
          <path strokeLinecap="round" strokeLinejoin="round" d="M12 4v16m8-8H4" />
        </svg>
        新对话
      </button>

      <div className="nav-section">
        {NAV.map((item) => (
          <button
            key={item.page}
            type="button"
            className={`nav-item${page === item.page ? " active" : ""}`}
            onClick={() => onNav(item.page)}
          >
            <NavIcon kind={item.icon} />
            {item.label}
          </button>
        ))}
      </div>

      <div className="sidebar-divider" />

      <div className="task-list">
        <button
          type="button"
          className={`sec-label workspace-section-toggle${workspacesCollapsed ? " collapsed" : ""}`}
          aria-expanded={!workspacesCollapsed}
          onClick={() => setWorkspacesCollapsed((value) => !value)}
        >
          <span className="workspace-section-caret">{workspacesCollapsed ? "▸" : "▾"}</span>
          <WorkspaceIcon /><span>Workspaces</span>
        </button>
        {!workspacesCollapsed ? (
          <>
            {pinned.map(renderWorkspace)}
            {chats.map((session) => (
              <SessionRow
                key={session.id}
                session={session}
                active={session.id === activeId}
                onSelect={onSelectSession}
                onMenu={openMenu}
              />
            ))}
            {unpinned.map(renderWorkspace)}
          </>
        ) : null}
      </div>

      {menu?.kind === "workspace" ? (
        <WorkspaceMenu
          x={menu.x}
          y={menu.y}
          pinned={pinnedWorkspaces.includes(menu.id)}
          onToggle={() => togglePinned(menu.id)}
          onRemove={() => {
            const cwd = menu.id;
            setMenu(null);
            setPinnedWorkspaces((prev) => {
              const next = prev.filter((item) => item !== cwd);
              writePinnedWorkspaces(next);
              return next;
            });
            onRemoveWorkspace?.(cwd);
          }}
        />
      ) : menu ? (
        <TaskMenu
          x={menu.x}
          y={menu.y}
          onRename={() => {
            const id = menu.id;
            setMenu(null);
            onRenameSession?.(id);
          }}
          onDelete={() => {
            const id = menu.id;
            setMenu(null);
            onDeleteSession?.(id);
          }}
        />
      ) : null}
    </aside>
  );
}
