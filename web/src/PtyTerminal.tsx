import { useEffect, useRef } from "react";
import { CanvasAddon } from "@xterm/addon-canvas";
import { FitAddon } from "@xterm/addon-fit";
import { Unicode11Addon } from "@xterm/addon-unicode11";
import { WebLinksAddon } from "@xterm/addon-web-links";
import { WebglAddon } from "@xterm/addon-webgl";
import { Terminal } from "@xterm/xterm";
import "@xterm/xterm/css/xterm.css";
import { ptyUrl } from "./api";
import { flushTermPaste, registerTermPaste } from "./localTerminal";

const THEME = {
  background: "#181818",
  foreground: "#cccccc",
  cursor: "#aeafad",
  cursorAccent: "#181818",
  selectionBackground: "#264f78",
  selectionForeground: "#ffffff",
  black: "#000000",
  red: "#cd3131",
  green: "#0dbc79",
  yellow: "#e5e510",
  blue: "#2472c8",
  magenta: "#bc3fbc",
  cyan: "#11a8cd",
  white: "#e5e5e5",
  brightBlack: "#666666",
  brightRed: "#f14c4c",
  brightGreen: "#23d18b",
  brightYellow: "#f5f543",
  brightBlue: "#3b8eea",
  brightMagenta: "#d670d6",
  brightCyan: "#29b8db",
  brightWhite: "#e5e5e5",
};

const IS_MAC = /Mac|iPhone|iPad/.test(navigator.platform);

function isCopyPasteChord(ev: KeyboardEvent): boolean {
  if (IS_MAC) return ev.metaKey && !ev.ctrlKey && !ev.altKey;
  return ev.ctrlKey && ev.shiftKey && !ev.metaKey;
}

function attachGpuRenderer(term: Terminal): () => void {
  try {
    const webgl = new WebglAddon();
    webgl.onContextLoss(() => {
      webgl.dispose();
      try {
        term.loadAddon(new CanvasAddon());
      } catch {
        /* DOM renderer */
      }
    });
    term.loadAddon(webgl);
    return () => webgl.dispose();
  } catch {
    try {
      const canvas = new CanvasAddon();
      term.loadAddon(canvas);
      return () => canvas.dispose();
    } catch {
      return () => undefined;
    }
  }
}

export default function PtyTerminal({
  query,
  title,
  chrome = true,
}: {
  query: string;
  title?: string;
  chrome?: boolean;
}) {
  const hostRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const host = hostRef.current;
    if (!host) return;

    const term = new Terminal({
      allowProposedApi: true,
      convertEol: false,
      cursorBlink: true,
      cursorStyle: "bar",
      cursorWidth: 2,
      cursorInactiveStyle: "outline",
      fontSize: 12,
      fontFamily: 'Menlo, Monaco, "Courier New", monospace',
      lineHeight: 1,
      letterSpacing: 0,
      scrollback: 10000,
      tabStopWidth: 8,
      macOptionIsMeta: true,
      macOptionClickForcesSelection: true,
      altClickMovesCursor: true,
      rightClickSelectsWord: false,
      allowTransparency: false,
      customGlyphs: true,
      drawBoldTextInBrightColors: true,
      rescaleOverlappingGlyphs: true,
      smoothScrollDuration: 0,
      scrollOnUserInput: true,
      fastScrollModifier: "alt",
      minimumContrastRatio: 1,
      wordSeparator: " ()[]{}'\"`,;:",
      theme: THEME,
    });
    const fit = new FitAddon();
    term.loadAddon(fit);
    term.loadAddon(new Unicode11Addon());
    term.unicode.activeVersion = "11";
    term.loadAddon(new WebLinksAddon());
    term.open(host);
    const disposeGpu = attachGpuRenderer(term);

    const ws = new WebSocket(ptyUrl(query));
    ws.binaryType = "arraybuffer";
    const sendPaste = (text: string) => {
      if (ws.readyState === WebSocket.OPEN) {
        term.paste(text);
        term.focus();
        return true;
      }
      return false;
    };
    const unregPaste = registerTermPaste(query, sendPaste);

    let lastCols = 0;
    let lastRows = 0;
    const pushSize = () => {
      if (ws.readyState !== WebSocket.OPEN || term.cols < 2 || term.rows < 2) return;
      if (term.cols === lastCols && term.rows === lastRows) return;
      lastCols = term.cols;
      lastRows = term.rows;
      ws.send(JSON.stringify({ type: "resize", cols: term.cols, rows: term.rows }));
    };
    let skippedFit = false;
    const layout = () => {
      if (document.body.classList.contains("resizing-chat") || document.body.classList.contains("resizing-tree")) {
        skippedFit = true;
        return;
      }
      skippedFit = false;
      try {
        fit.fit();
      } catch {
        /* host not laid out yet */
      }
      pushSize();
    };
    const flushFit = () => {
      if (!skippedFit) return;
      window.requestAnimationFrame(layout);
    };

    ws.onopen = () => {
      layout();
      term.focus();
      flushTermPaste(query);
    };
    ws.onmessage = (ev) => {
      if (typeof ev.data === "string") {
        if (ev.data.startsWith("{") && ev.data.includes("error")) {
          try {
            const err = JSON.parse(ev.data) as { error?: string };
            term.write(`\r\n\x1b[31m${err.error || "终端错误"}\x1b[0m\r\n`);
            return;
          } catch {
            /* fall through */
          }
        }
        term.write(ev.data);
      } else {
        term.write(new Uint8Array(ev.data as ArrayBuffer));
      }
    };
    ws.onerror = () => {
      term.write("\r\n\x1b[31m[无法连接终端]\x1b[0m\r\n");
    };
    term.onData((data) => {
      if (ws.readyState === WebSocket.OPEN) ws.send(data);
    });
    term.onResize(pushSize);

    term.attachCustomKeyEventHandler((ev) => {
      if (ev.type !== "keydown" || ev.isComposing) return true;
      if (!isCopyPasteChord(ev)) return true;
      const key = ev.key.toLowerCase();
      if (key === "c") {
        if (term.hasSelection()) void navigator.clipboard.writeText(term.getSelection());
        return false;
      }
      if (key === "v") {
        void navigator.clipboard.readText().then((text) => {
          if (text) term.paste(text);
        });
        return false;
      }
      if (key === "a") {
        term.selectAll();
        return false;
      }
      if (key === "k") {
        term.clear();
        return false;
      }
      return true;
    });

    const onMouseDown = () => term.focus();
    const onContextMenu = (ev: MouseEvent) => {
      ev.preventDefault();
      if (term.hasSelection()) {
        void navigator.clipboard.writeText(term.getSelection());
        return;
      }
      void navigator.clipboard.readText().then((text) => {
        if (text) term.paste(text);
      });
    };
    host.addEventListener("mousedown", onMouseDown);
    host.addEventListener("contextmenu", onContextMenu);

    const ro = new ResizeObserver(() => layout());
    ro.observe(host);
    window.addEventListener("pointerup", flushFit);
    const later = window.setTimeout(layout, 40);
    void document.fonts.ready.then(layout);

    return () => {
      window.clearTimeout(later);
      window.removeEventListener("pointerup", flushFit);
      host.removeEventListener("mousedown", onMouseDown);
      host.removeEventListener("contextmenu", onContextMenu);
      ro.disconnect();
      unregPaste();
      ws.close();
      try {
        term.dispose();
      } catch {
        try {
          disposeGpu();
        } catch {
          /* already torn down */
        }
      }
    };
  }, [query]);

  return (
    <div className={`pty-panel${chrome ? "" : " pty-embedded"}`}>
      {chrome ? (
        <div className="pty-bar">
          <span className="pty-tab">{title || "terminal"}</span>
        </div>
      ) : null}
      <div className="pty" ref={hostRef} />
    </div>
  );
}
