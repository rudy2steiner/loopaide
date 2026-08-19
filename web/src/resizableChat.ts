import { useCallback, useEffect, useRef, useState, type CSSProperties, type KeyboardEvent, type PointerEvent } from "react";

export const DEFAULT_CHAT_WIDTH = 480;
export const MIN_CHAT_WIDTH = 380;
export const MAX_CHAT_WIDTH = 720;
export const MIN_WORKSPACE_WIDTH = 520;

const STORAGE_KEY = "loopaide.chatWidth";

export function clampChatWidth(requested: number, containerWidth: number): number {
  const roomForChat = Math.max(MIN_CHAT_WIDTH, containerWidth - MIN_WORKSPACE_WIDTH);
  return Math.min(Math.max(requested, MIN_CHAT_WIDTH), MAX_CHAT_WIDTH, roomForChat);
}

/** Skip no-op / in-drag observations so ResizeObserver cannot fight pointermove. */
export function widthAfterContainerResize(
  desired: number,
  containerWidth: number,
  previousContainerWidth: number,
  dragging: boolean,
): number | null {
  if (dragging) return null;
  if (Math.abs(containerWidth - previousContainerWidth) < 0.5) return null;
  return clampChatWidth(desired, containerWidth);
}

function storedWidth(): number {
  if (typeof window === "undefined") return DEFAULT_CHAT_WIDTH;
  const value = Number(window.localStorage.getItem(STORAGE_KEY));
  return Number.isFinite(value) && value > 0 ? value : DEFAULT_CHAT_WIDTH;
}

export function useResizableChat() {
  const splitRef = useRef<HTMLDivElement | null>(null);
  const [width, setWidth] = useState(storedWidth);
  const desiredRef = useRef(width);
  const draggingRef = useRef(false);
  const containerWidthRef = useRef(0);

  const resizeTo = useCallback((requested: number) => {
    desiredRef.current = requested;
    const containerWidth = splitRef.current?.getBoundingClientRect().width ?? 1400;
    setWidth(clampChatWidth(requested, containerWidth));
  }, []);

  useEffect(() => {
    if (draggingRef.current) return;
    window.localStorage.setItem(STORAGE_KEY, String(width));
  }, [width]);

  useEffect(() => {
    const split = splitRef.current;
    if (!split || typeof ResizeObserver === "undefined") return;
    containerWidthRef.current = split.getBoundingClientRect().width;
    const observer = new ResizeObserver((entries) => {
      const containerWidth = entries[0]?.contentRect.width || split.getBoundingClientRect().width;
      const next = widthAfterContainerResize(
        desiredRef.current,
        containerWidth,
        containerWidthRef.current,
        draggingRef.current,
      );
      containerWidthRef.current = containerWidth;
      if (next == null) return;
      setWidth((current) => (current === next ? current : next));
    });
    observer.observe(split);
    return () => observer.disconnect();
  }, []);

  const onPointerDown = useCallback(
    (event: PointerEvent<HTMLDivElement>) => {
      if (window.matchMedia("(max-width: 1200px)").matches) return;
      event.preventDefault();
      const startX = event.clientX;
      const startWidth = width;
      draggingRef.current = true;
      document.body.classList.add("resizing-chat");
      let frame = 0;
      const move = (next: globalThis.PointerEvent) => {
        const requested = startWidth + startX - next.clientX;
        desiredRef.current = requested;
        if (frame) return;
        frame = window.requestAnimationFrame(() => {
          frame = 0;
          const containerWidth = splitRef.current?.getBoundingClientRect().width ?? 1400;
          setWidth(clampChatWidth(desiredRef.current, containerWidth));
        });
      };
      const finish = () => {
        if (frame) window.cancelAnimationFrame(frame);
        const containerWidth = splitRef.current?.getBoundingClientRect().width ?? 1400;
        const next = clampChatWidth(desiredRef.current, containerWidth);
        setWidth(next);
        window.localStorage.setItem(STORAGE_KEY, String(next));
        draggingRef.current = false;
        document.body.classList.remove("resizing-chat");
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
      if (event.key === "ArrowLeft") {
        event.preventDefault();
        resizeTo(width + 16);
      } else if (event.key === "ArrowRight") {
        event.preventDefault();
        resizeTo(width - 16);
      }
    },
    [resizeTo, width],
  );

  const style = { "--chat-width": `${width}px` } as CSSProperties;
  return {
    splitRef,
    style,
    separatorProps: {
      role: "separator",
      tabIndex: 0,
      "aria-label": "调整聊天侧栏宽度",
      "aria-orientation": "vertical" as const,
      "aria-valuemin": MIN_CHAT_WIDTH,
      "aria-valuemax": MAX_CHAT_WIDTH,
      "aria-valuenow": Math.round(width),
      onPointerDown,
      onKeyDown,
      onDoubleClick: () => resizeTo(DEFAULT_CHAT_WIDTH),
    },
  };
}
