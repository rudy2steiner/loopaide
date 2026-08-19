export type CiteRange = { path: string; start: number; end: number };

/** Optional leading @ for old transcripts; new cites are relative path:line. */
const CITE_TOKEN_SRC =
  "@?((?:[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+\\.[A-Za-z0-9]+|(?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+):(\\d+)(?:-(\\d+))?";

export function citeTokenGlobal(): RegExp {
  return new RegExp(CITE_TOKEN_SRC, "g");
}

export function formatCite(path: string, start: number, end = start): string {
  const clean = path.replace(/^[@\s]+/, "").replace(/\\/g, "/");
  const a = Math.max(1, Math.min(start, end));
  const b = Math.max(1, Math.max(start, end));
  return a === b ? `${clean}:${a}` : `${clean}:${a}-${b}`;
}

export function citeFromClick(path: string, line: number, shift = false, anchor?: number): string {
  if (shift && anchor != null) return formatCite(path, anchor, line);
  return formatCite(path, line);
}

export function citeFromSelection(path: string, startLine: number, endLine: number): string {
  return formatCite(path, startLine, endLine);
}

export function citeEditorToken(
  path: string,
  selection: { startLine: number; endLine: number; empty: boolean } | null,
  line: number | null,
): string | null {
  if (!path) return null;
  if (selection && !selection.empty) return citeFromSelection(path, selection.startLine, selection.endLine);
  if (line != null) return citeFromClick(path, line);
  return null;
}

export function citeSurface(termOpen: boolean): "chat" | "term" {
  return termOpen ? "term" : "chat";
}

export function parseCite(raw: string): CiteRange | null {
  const m = raw.trim().match(new RegExp(CITE_TOKEN_SRC));
  if (!m) return null;
  const start = Number(m[2]);
  const end = m[3] ? Number(m[3]) : start;
  if (!Number.isFinite(start) || start < 1) return null;
  return { path: m[1], start, end: Number.isFinite(end) && end >= 1 ? end : start };
}

export function insertCiteToken(
  input: string,
  token: string,
  caret = input.length,
): { text: string; caret: number } {
  const range = atRange(input, caret);
  if (range) {
    const next = input.slice(0, range.start) + token + input.slice(range.end);
    return { text: next, caret: range.start + token.length };
  }
  const before = input.slice(0, caret);
  const after = input.slice(caret);
  const pad = before.length > 0 && !/\s$/.test(before) ? " " : "";
  const insert = pad + token;
  return { text: before + insert + after, caret: before.length + insert.length };
}

export function atQuery(text: string, caret: number): string | null {
  const range = atRange(text, caret);
  return range ? text.slice(range.start + 1, range.end) : null;
}

export function insertAtMarker(text: string, caret: number): { text: string; caret: number } {
  if (atRange(text, caret)) {
    return { text, caret: Math.max(0, Math.min(caret, text.length)) };
  }
  const pos = Math.max(0, Math.min(caret, text.length));
  const before = text.slice(0, pos);
  const after = text.slice(pos);
  const pad = before.length > 0 && !/\s$/.test(before) ? " " : "";
  const insert = pad + "@";
  return { text: before + insert + after, caret: before.length + insert.length };
}

export function filterCiteFiles(files: { path: string }[], query: string): { path: string }[] {
  const q = query.trim().toLowerCase();
  if (!q) return files;
  return files.filter((file) => file.path.toLowerCase().includes(q));
}

function atRange(text: string, caret: number): { start: number; end: number } | null {
  const pos = Math.max(0, Math.min(caret, text.length));
  let start = pos;
  while (start > 0 && /[A-Za-z0-9_./-]/.test(text.charAt(start - 1))) start--;
  if (start > 0 && text.charAt(start - 1) === "@") start--;
  if (start >= text.length || text.charAt(start) !== "@") return null;
  if (start > 0 && !/\s/.test(text.charAt(start - 1))) return null;
  let end = start + 1;
  while (end < text.length && /[A-Za-z0-9_./-]/.test(text.charAt(end))) end++;
  if (pos < start || pos > end) return null;
  return { start, end };
}

export function findCites(text: string): CiteRange[] {
  const out: CiteRange[] = [];
  const re = citeTokenGlobal();
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    const parsed = parseCite(m[0]);
    if (parsed) out.push(parsed);
  }
  return out;
}
