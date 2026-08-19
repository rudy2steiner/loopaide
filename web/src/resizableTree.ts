import { useCallback, useEffect, useRef, useState, type CSSProperties, type KeyboardEvent, type PointerEvent } from "react";

export const DEFAULT_TREE_WIDTH = 240;
export const MIN_TREE_WIDTH = 160;
export const MAX_TREE_WIDTH = 420;
export const MIN_EDITOR_WIDTH = 280;

const STORAGE_KEY = "loopaide.treeWidth";

export function clampTreeWidth(requested: number, containerWidth: number): number {
  const room = Math.max(MIN_TREE_WIDTH, containerWidth - MIN_EDITOR_WIDTH);
  return Math.min(Math.max(requested, MIN_TREE_WIDTH), MAX_TREE_WIDTH, room);
}

function storedWidth(): number {
  if (typeof window === "undefined") return DEFAULT_TREE_WIDTH;
  const value = Number(window.localStorage.getItem(STORAGE_KEY));
  return Number.isFinite(value) && value > 0 ? value : DEFAULT_TREE_WIDTH;
}

export function useResizableTree() {
  const paneRef = useRef<HTMLDivElement | null>(null);
  const [width, setWidth] = useState(storedWidth);
  const desiredRef = useRef(width);
  const draggingRef = useRef(false);
  const containerWidthRef = useRef(0);

  const resizeTo = useCallback((requested: number) => {
    desiredRef.current = requested;
    const containerWidth = paneRef.current?.getBoundingClientRect().width ?? 800;
    setWidth(clampTreeWidth(requested, containerWidth));
  }, []);

  useEffect(() => {
    if (draggingRef.current) return;
    window.localStorage.setItem(STORAGE_KEY, String(width));
  }, [width]);

  useEffect(() => {
    const pane = paneRef.current;
    if (!pane || typeof ResizeObserver === "undefined") return;
    containerWidthRef.current = pane.getBoundingClientRect().width;
    const observer = new ResizeObserver((entries) => {
      const containerWidth = entries[0]?.contentRect.width || pane.getBoundingClientRect().width;
      const previous = containerWidthRef.current;
      containerWidthRef.current = containerWidth;
      if (draggingRef.current) return;
      if (Math.abs(containerWidth - previous) < 0.5) return;
      const next = clampTreeWidth(desiredRef.current, containerWidth);
      setWidth((current) => (current === next ? current : next));
    });
    observer.observe(pane);
    return () => observer.disconnect();
  }, []);

  const onPointerDown = useCallback(
    (event: PointerEvent<HTMLDivElement>) => {
      event.preventDefault();
      const startX = event.clientX;
      const startWidth = width;
      draggingRef.current = true;
      document.body.classList.add("resizing-tree");
      let frame = 0;
      const move = (next: globalThis.PointerEvent) => {
        desiredRef.current = startWidth + next.clientX - startX;
        if (frame) return;
        frame = window.requestAnimationFrame(() => {
          frame = 0;
          const containerWidth = paneRef.current?.getBoundingClientRect().width ?? 800;
          setWidth(clampTreeWidth(desiredRef.current, containerWidth));
        });
      };
      const finish = () => {
        if (frame) window.cancelAnimationFrame(frame);
        const containerWidth = paneRef.current?.getBoundingClientRect().width ?? 800;
        const next = clampTreeWidth(desiredRef.current, containerWidth);
        setWidth(next);
        window.localStorage.setItem(STORAGE_KEY, String(next));
        draggingRef.current = false;
        document.body.classList.remove("resizing-tree");
        window.removeEventListener("pointermove", move);
        window.removeEventListener("pointerup", finish);
      };
      window.addEventListener("pointermove", move);
      window.addEventListener("pointerup", finish, { once: true });
    },
    [width],
  );

  const onKeyDown = useCallback(
    (event: KeyboardEvent<HTMLDivElement>) => {
      if (event.key === "ArrowRight") {
        event.preventDefault();
        resizeTo(width + 16);
      } else if (event.key === "ArrowLeft") {
        event.preventDefault();
        resizeTo(width - 16);
      }
    },
    [resizeTo, width],
  );

  const style = { "--tree-width": `${width}px` } as CSSProperties;
  return {
    paneRef,
    style,
    separatorProps: {
      role: "separator",
      tabIndex: 0,
      "aria-label": "调整工作区栏宽度",
      "aria-orientation": "vertical" as const,
      "aria-valuemin": MIN_TREE_WIDTH,
      "aria-valuemax": MAX_TREE_WIDTH,
      "aria-valuenow": Math.round(width),
      onPointerDown,
      onKeyDown,
      onDoubleClick: () => resizeTo(DEFAULT_TREE_WIDTH),
    },
  };
}
