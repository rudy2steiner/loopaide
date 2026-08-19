import { fileIconKind, type FileIconKind } from "./fileIcons";

const C = {
  folder: "#dcb67a",
  src: "#e37933",
  pub: "#519aba",
  test: "#54c571",
  cfg: "#8b7ec8",
  java: "#b07219",
  html: "#e37933",
  xml: "#e37933",
  json: "#cbcb41",
  ts: "#498aff",
  js: "#cbcb41",
  css: "#563d7c",
  md: "#519aba",
  yaml: "#cb171e",
  prop: "#6d8086",
  shell: "#89e051",
  win: "#0078d7",
  git: "#f14e32",
  maven: "#c71a36",
  vite: "#badc58",
  npm: "#cb3837",
  img: "#a074c4",
  svg: "#ffb13b",
  py: "#3572a5",
  go: "#00add8",
  rust: "#dea584",
  kt: "#a97bff",
  c: "#555555",
  sql: "#e38c00",
  docker: "#2496ed",
  file: "#6d8086",
};

function Folder({ fill, open }: { fill: string; open?: boolean }) {
  if (open) {
    return (
      <svg viewBox="0 0 16 16" aria-hidden="true">
        <path
          fill={fill}
          d="M1.5 4.5A1.5 1.5 0 0 1 3 3h3.2L7.7 4.5H13A1.5 1.5 0 0 1 14.5 6v.6l-1.2 6.2A1.2 1.2 0 0 1 12.1 14H3.2A1.2 1.2 0 0 1 2 12.9L1.5 6.8z"
        />
        <path fill={fill} opacity=".72" d="M2 7h12.2l-1.15 5.7H3.15z" />
      </svg>
    );
  }
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <path
        fill={fill}
        d="M2 3.6A1.6 1.6 0 0 1 3.6 2h3.1L8.2 3.6H13a1.5 1.5 0 0 1 1.5 1.5V12a1.5 1.5 0 0 1-1.5 1.5H3.5A1.5 1.5 0 0 1 2 12z"
      />
    </svg>
  );
}

function Badge({ fill, label }: { fill: string; label: string }) {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <rect width="14" height="14" x="1" y="1" rx="2.5" fill={fill} />
      <text
        x="8"
        y="11.2"
        textAnchor="middle"
        fill="#fff"
        fontSize={label.length > 2 ? 6.2 : 7.2}
        fontFamily="ui-sans-serif, system-ui, sans-serif"
        fontWeight="700"
      >
        {label}
      </text>
    </svg>
  );
}

function Glyph({ fill, d }: { fill: string; d: string }) {
  return (
    <svg viewBox="0 0 16 16" aria-hidden="true">
      <path fill={fill} d={d} />
    </svg>
  );
}

function icon(kind: FileIconKind, open?: boolean) {
  switch (kind) {
    case "folder":
      return <Folder fill={C.folder} open={open} />;
    case "folder-open":
      return <Folder fill={C.folder} open />;
    case "folder-src":
      return <Folder fill={C.src} open={open} />;
    case "folder-public":
      return <Folder fill={C.pub} open={open} />;
    case "folder-test":
      return <Folder fill={C.test} open={open} />;
    case "folder-config":
      return <Folder fill={C.cfg} open={open} />;
    case "java":
      return (
        <svg viewBox="0 0 16 16" aria-hidden="true">
          <path
            fill={C.java}
            d="M6.2 1.7c.5 1.1-.15 1.95-.15 1.95S7.4 2.9 7.15 1.55c1.55.75 1.2 3.15.3 4.2-1.2 1.25-2.55 1-2.55 1s1.55.15 2.6-1.05C8.7 4.45 8.25 2.55 6.2 1.7z"
          />
          <path
            fill={C.java}
            d="M3.6 7.4h6.4v3.5c0 1.35-1.1 2.4-2.4 2.4H6c-1.3 0-2.4-1.05-2.4-2.4zm6.4.5h1.35a1.65 1.65 0 1 1 0 3.3H10z"
          />
          <path fill={C.java} d="M4.2 13.85h6.1c.9-.55 1.55-1.2 1.9-1.9H4.55c-.5.55-1.05 1.25-1.55 1.9z" />
        </svg>
      );
    case "html":
      return Glyph({
        fill: C.html,
        d: "M3.2 3 4 12.4 8 13.6l4-1.2.8-9.4zm6.95 3.15H6.05l.12 1.35h3.85l-.4 4.05L8 12.05l-1.6-.45-.1-1.15H5.05l.18 2.15L8 13.4l2.75-.8z",
      });
    case "xml":
      return Glyph({
        fill: C.xml,
        d: "M5.1 4.2 2.2 8l2.9 3.8h1.55L3.85 8l2.8-3.8zm5.8 0h-1.55L11.15 8l-2.8 3.8h1.55L13.8 8z",
      });
    case "json":
      return Glyph({
        fill: C.json,
        d: "M6.1 2.5c-1.7 0-2.4 1.15-2.4 2.35v1.2c0 .7-.55 1.05-1.2 1.15v1.6c.65.1 1.2.45 1.2 1.15v1.2c0 1.2.7 2.35 2.4 2.35h.7V12.2h-.45c-.7 0-1.05-.4-1.05-1.15V9.5c0-1.05-.7-1.45-1.35-1.5.65-.05 1.35-.45 1.35-1.5V4.95c0-.75.35-1.15 1.05-1.15h.45V2.5zm3.8 0v1.3h.45c.7 0 1.05.4 1.05 1.15V6.5c0 1.05.7 1.45 1.35 1.5-.65.05-1.35.45-1.35 1.5v1.55c0 .75-.35 1.15-1.05 1.15h-.45v1.3h.7c1.7 0 2.4-1.15 2.4-2.35v-1.2c0-.7.55-1.05 1.2-1.15V7.2c-.65-.1-1.2-.45-1.2-1.15v-1.2c0-1.2-.7-2.35-2.4-2.35z",
      });
    case "ts":
      return <Badge fill={C.ts} label="TS" />;
    case "js":
      return <Badge fill={C.js} label="JS" />;
    case "css":
      return <Badge fill={C.css} label="#" />;
    case "markdown":
      return Glyph({
        fill: C.md,
        d: "M2.2 3.4h11.6v9.2H2.2zm2 7.4V5.8h1.2l1.3 2.1L8 5.8h1.2v4.99H8V8.05L6.7 10.1 5.4 8.05v2.75zm6.2.15-1.7-2.35h1.15V5.8h1.15v2.6h1.15z",
      });
    case "yaml":
      return <Badge fill={C.yaml} label="Y" />;
    case "properties":
      return Glyph({
        fill: C.prop,
        d: "M8 1.6a6.4 6.4 0 1 1 0 12.8A6.4 6.4 0 0 1 8 1.6zm0 2.1a1.4 1.4 0 0 0-1.4 1.4v.7H5.3v1.4h1.3v3.5h1.4V7.2h.7l.9 1.5h1.6L9.9 7.05A2.5 2.5 0 0 0 8 3.7z",
      });
    case "shell":
      return Glyph({
        fill: C.shell,
        d: "M3 3.2h10A1.3 1.3 0 0 1 14.3 4.5v7A1.3 1.3 0 0 1 13 12.8H3A1.3 1.3 0 0 1 1.7 11.5v-7A1.3 1.3 0 0 1 3 3.2zm1.6 2.2 2.4 2.1-2.4 2.1.9 1 3.4-3.1-3.4-3.1zm4.3 5.1h3.4v1.1H8.9z",
      });
    case "windows":
      return Glyph({
        fill: C.win,
        d: "M2.2 3.4 7.6 2.7v4.55H2.2zm5.7-.8 6-.7v6.05H7.9zM2.2 8.4h5.4V13.3L2.2 12.5zm5.7.15h5.9V13.8l-5.9-.85z",
      });
    case "git":
      return Glyph({
        fill: C.git,
        d: "M14.2 7.35 8.65 1.8a1.2 1.2 0 0 0-1.7 0L5.7 3.05l2.15 2.15a1.45 1.45 0 0 1 1.85 1.85l2.07 2.07a1.45 1.45 0 1 1-.7.7L8.95 7.7v4.55a1.45 1.45 0 1 1-1.2 0V7.62a1.45 1.45 0 0 1-.78-1.9L4.85 3.6 1.8 6.65a1.2 1.2 0 0 0 0 1.7l5.55 5.55a1.2 1.2 0 0 0 1.7 0l5.15-5.15a1.2 1.2 0 0 0 0-1.7z",
      });
    case "maven":
      return Glyph({
        fill: C.maven,
        d: "M8 1.5c2.4 2.3 3.8 4.35 3.8 6.35A3.8 3.8 0 1 1 4.2 7.85C4.2 5.85 5.6 3.8 8 1.5zm0 4.1c-.85 1-1.45 1.9-1.45 2.7A1.45 1.45 0 1 0 8 7.85c0-.75.55-1.6 1.45-2.7C8.7 5.7 8.3 5.55 8 5.6z",
      });
    case "vite":
      return Glyph({
        fill: C.vite,
        d: "M8 1.4 14.4 13H1.6zm0 3.1L4.7 11.4h6.6z",
      });
    case "npm":
      return (
        <svg viewBox="0 0 16 16" aria-hidden="true">
          <rect width="14" height="14" x="1" y="1" rx="2" fill={C.npm} />
          <path fill="#fff" d="M4 4h8v8H9.2V6.6H6.8V12H4z" />
        </svg>
      );
    case "image":
      return Glyph({
        fill: C.img,
        d: "M2.2 3.2h11.6v9.6H2.2zm1.3 1.3v7h9v-7zm1.4 1.2a1.05 1.05 0 1 1 0 2.1 1.05 1.05 0 0 1 0-2.1zM4 10.6l2.3-2.6 1.7 1.7 2.3-2.7 1.7 1.9v1.7z",
      });
    case "svg":
      return <Badge fill={C.svg} label="S" />;
    case "python":
      return <Badge fill={C.py} label="Py" />;
    case "go":
      return <Badge fill={C.go} label="Go" />;
    case "rust":
      return <Badge fill={C.rust} label="Rs" />;
    case "kotlin":
      return <Badge fill={C.kt} label="Kt" />;
    case "c":
      return <Badge fill={C.c} label="C" />;
    case "sql":
      return <Badge fill={C.sql} label="Q" />;
    case "docker":
      return Glyph({
        fill: C.docker,
        d: "M1.8 8.6h1.55V7.15H1.8zm1.85 0H5.2V7.15H3.65zm1.85 0h1.55V7.15H5.5zm0-1.75h1.55V5.4H5.5zm1.85 1.75h1.55V7.15H7.35zm0-1.75h1.55V5.4H7.35zm0-1.75h1.55V3.65H7.35zm1.85 3.5H10.75V7.15H9.2zm1.7 1.15c.2.55.2 1.15.05 1.7C10.2 13.3 7.7 14 4.9 13.15 2.6 12.45 1.7 10.7 1.6 9.75h12.15c.55 0 1.05-.2 1.25-.7.45-1.15-.15-2.45-1.35-2.7-.3-1.15-1.15-1.7-1.15-1.7s.45 1.3-.2 2.1z",
      });
    default:
      return Glyph({
        fill: C.file,
        d: "M4 1.8h5.1L12.4 5.1V14.2H4zm5 1.3v2.4h2.4z",
      });
  }
}

export function FileIcon({
  path,
  dir,
  open,
}: {
  path: string;
  dir?: boolean;
  open?: boolean;
}) {
  const kind = fileIconKind(path, { dir, open });
  return (
    <span className={`file-icon file-icon-${kind}`} aria-hidden="true">
      {icon(kind, open)}
    </span>
  );
}
