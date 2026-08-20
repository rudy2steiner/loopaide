export const DEFAULT_TERM_HEIGHT = 220;
export const MIN_TERM_HEIGHT = 96;

export function shellPtyQuery(loopId: string, termId: string, dir = "", cwd = ""): string {
  const q = new URLSearchParams({ loopId, target: "shell", termId });
  if (dir) q.set("dir", dir);
  if (cwd) q.set("cwd", cwd);
  return q.toString();
}

export function nextTermId(existing: string[]): string {
  const used = new Set(existing);
  let n = 1;
  while (used.has(String(n))) n += 1;
  return String(n);
}

export function clampTermHeight(requested: number, containerHeight: number): number {
  const max = Math.max(MIN_TERM_HEIGHT, Math.floor(containerHeight * 0.55));
  return Math.min(Math.max(requested, MIN_TERM_HEIGHT), max);
}

export function resolveTermPasteTarget(
  loopId: string,
  ids: string[],
  active: string,
  dirs: Record<string, string> = {},
  cwd = "",
): { ids: string[]; active: string; key: string } {
  const nextIds = ids.length ? ids : ["1"];
  const id = nextIds.includes(active) ? active : nextIds[0];
  return { ids: nextIds, active: id, key: shellPtyQuery(loopId, id, dirs[id] || "", cwd) };
}

type PasteFn = (text: string) => boolean | void;
const pastes = new Map<string, PasteFn>();
const pending = new Map<string, string>();

function deliver(key: string, text: string): boolean {
  const fn = pastes.get(key);
  if (!fn) {
    pending.set(key, text);
    return false;
  }
  if (fn(text) === false) {
    pending.set(key, text);
    return false;
  }
  pending.delete(key);
  return true;
}

export function registerTermPaste(key: string, paste: PasteFn): () => void {
  pastes.set(key, paste);
  const queued = pending.get(key);
  if (queued != null) deliver(key, queued);
  return () => {
    if (pastes.get(key) === paste) pastes.delete(key);
  };
}

export function pasteIntoTerm(key: string, text: string): boolean {
  if (!text) return false;
  return deliver(key, text);
}

export function flushTermPaste(key: string): boolean {
  const queued = pending.get(key);
  if (queued == null) return false;
  return deliver(key, queued);
}
