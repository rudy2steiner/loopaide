export type HunkLine = { kind: "ctx" | "add" | "del"; text: string };

export type EditHunk = { lines: HunkLine[]; added: number; removed: number };

const CONTEXT = 2;

function linesOf(text: string | undefined): string[] {
  if (!text) return [];
  const parts = text.split("\n");
  if (parts.at(-1) === "") parts.pop();
  return parts;
}

export function editHunk(oldString?: string, newString?: string, context = CONTEXT): EditHunk | null {
  if (oldString == null && newString == null) return null;
  const oldLines = linesOf(oldString);
  const newLines = linesOf(newString);
  if (!oldLines.length && !newLines.length) return null;

  let prefix = 0;
  while (prefix < oldLines.length && prefix < newLines.length && oldLines[prefix] === newLines[prefix]) {
    prefix += 1;
  }
  let suffix = 0;
  while (
    suffix < oldLines.length - prefix
    && suffix < newLines.length - prefix
    && oldLines[oldLines.length - 1 - suffix] === newLines[newLines.length - 1 - suffix]
  ) {
    suffix += 1;
  }

  const before = Math.min(context, prefix);
  const after = Math.min(context, suffix);
  const lines: HunkLine[] = [];
  for (let i = prefix - before; i < prefix; i += 1) {
    lines.push({ kind: "ctx", text: oldLines[i] });
  }
  const removed = oldLines.length - prefix - suffix;
  const added = newLines.length - prefix - suffix;
  for (let i = prefix; i < prefix + removed; i += 1) {
    lines.push({ kind: "del", text: oldLines[i] });
  }
  for (let i = prefix; i < prefix + added; i += 1) {
    lines.push({ kind: "add", text: newLines[i] });
  }
  for (let i = 0; i < after; i += 1) {
    lines.push({ kind: "ctx", text: oldLines[oldLines.length - suffix + i] });
  }
  return { lines, added, removed };
}

export function hunkDelta(hunk: EditHunk): string {
  if (hunk.added && !hunk.removed) return `+${hunk.added}`;
  if (hunk.removed && !hunk.added) return `-${hunk.removed}`;
  if (hunk.added && hunk.removed) return `+${hunk.added} -${hunk.removed}`;
  return "";
}
