import { lazy, Suspense, useCallback, useEffect, useRef, useState, type PointerEvent } from "react";
import {
  clampTermHeight,
  DEFAULT_TERM_HEIGHT,
  nextTermId,
  pasteIntoTerm,
  resolveTermPasteTarget,
  shellPtyQuery,
} from "./localTerminal";

const PtyTerminal = lazy(() => import("./PtyTerminal"));

export function useLocalTerminal(loopId: string, cwd = "") {
  const [open, setOpen] = useState(false);
  const [ids, setIds] = useState<string[]>([]);
  const [dirs, setDirs] = useState<Record<string, string>>({});
  const [active, setActive] = useState("1");
  const [height, setHeight] = useState(DEFAULT_TERM_HEIGHT);
  const hostRef = useRef<HTMLDivElement | null>(null);

  const closeAll = useCallback(() => {
    setIds([]);
    setDirs({});
    setOpen(false);
  }, []);

  const toggle = useCallback(() => {
    setOpen((was) => {
      if (was) {
        setIds([]);
        return false;
      }
      setIds((prev) => (prev.length ? prev : ["1"]));
      return true;
    });
  }, []);

  useEffect(() => {
    setIds([]);
    setDirs({});
    setOpen(false);
    setActive("1");
  }, [loopId]);

  useEffect(() => {
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key !== "`" || ev.altKey || ev.shiftKey) return;
      if (!ev.ctrlKey && !ev.metaKey) return;
      ev.preventDefault();
      toggle();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [toggle]);

  function add(dir = "") {
    const id = nextTermId(ids);
    setIds((prev) => [...prev, id]);
    if (dir) setDirs((prev) => ({ ...prev, [id]: dir }));
    setActive(id);
    setOpen(true);
  }

  const openAt = useCallback(
    (dir: string) => {
      setOpen(true);
      setIds((prev) => {
        const id = nextTermId(prev);
        setActive(id);
        setDirs((cur) => ({ ...cur, [id]: dir }));
        return [...prev, id];
      });
    },
    [],
  );

  const paste = useCallback(
    (text: string) => {
      if (!text) return;
      const target = resolveTermPasteTarget(loopId, ids, active, dirs, cwd);
      setOpen(true);
      setIds(target.ids);
      setActive(target.active);
      pasteIntoTerm(target.key, text);
    },
    [loopId, cwd, ids, active, dirs],
  );

  function closeTab(id: string) {
    const next = ids.filter((item) => item !== id);
    setIds(next);
    if (!next.length) {
      setOpen(false);
      return;
    }
    if (active === id) setActive(next[next.length - 1]);
  }

  function onResizePointer(event: PointerEvent<HTMLDivElement>) {
    event.preventDefault();
    const startY = event.clientY;
    const startH = height;
    const move = (next: globalThis.PointerEvent) => {
      const container = hostRef.current?.parentElement?.getBoundingClientRect().height ?? 800;
      setHeight(clampTermHeight(startH + startY - next.clientY, container));
    };
    const finish = () => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", finish);
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", finish, { once: true });
  }

  const panel =
    open && ids.length ? (
      <div className="local-term" ref={hostRef} style={{ height }}>
        <div
          className="term-resizer"
          role="separator"
          aria-orientation="horizontal"
          aria-label="调整终端高度"
          onPointerDown={onResizePointer}
        />
        <div className="local-term-bar">
          {ids.map((id) => (
            <button
              key={id}
              type="button"
              className={`pty-tab${id === active ? " active" : ""}`}
              onClick={() => setActive(id)}
            >
              terminal {id}
              <span
                className="term-x"
                role="button"
                tabIndex={0}
                onClick={(ev) => {
                  ev.stopPropagation();
                  closeTab(id);
                }}
                onKeyDown={(ev) => {
                  if (ev.key === "Enter" || ev.key === " ") {
                    ev.preventDefault();
                    ev.stopPropagation();
                    closeTab(id);
                  }
                }}
              >
                ×
              </span>
            </button>
          ))}
          <button type="button" className="term-add" onClick={() => add()} title="新建终端">
            +
          </button>
          <span className="spacer" />
          <button type="button" className="term-add" onClick={closeAll} title="关闭终端">
            ×
          </button>
        </div>
        <div className="local-term-body">
          {ids.map((id) => (
            <div key={id} className={`pty-slot${id === active ? " active" : ""}`}>
              <Suspense fallback={<div className="term-loading">正在加载终端…</div>}>
                <PtyTerminal query={shellPtyQuery(loopId, id, dirs[id] || "", cwd)} chrome={false} />
              </Suspense>
            </div>
          ))}
        </div>
      </div>
    ) : null;

  return { open, toggle, openAt, paste, panel };
}
