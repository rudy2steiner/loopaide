import type { ChatItem } from "./chatItems";

const PREFIX = "chat:";
const MAX_ITEMS = 200;

function cacheKey(query: { workerId?: string; sessionId?: string; loopId?: string; taskId?: string; target?: string }): string | null {
  if (query.workerId) return PREFIX + query.workerId;
  if (query.sessionId) return PREFIX + query.sessionId;
  if (query.loopId) return PREFIX + query.loopId + (query.taskId ? ":" + query.taskId : ":main");
  return null;
}

function sanitize(items: ChatItem[]): ChatItem[] {
  return items
    .filter((item) => !(item.role === "execution" && item.type === "pending"))
    .slice(-MAX_ITEMS);
}

export function loadCache(query: Parameters<typeof cacheKey>[0]): ChatItem[] | null {
  const key = cacheKey(query);
  if (!key) return null;
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    return JSON.parse(raw) as ChatItem[];
  } catch {
    return null;
  }
}

export function saveCache(query: Parameters<typeof cacheKey>[0], items: ChatItem[]): void {
  const key = cacheKey(query);
  if (!key) return;
  try {
    localStorage.setItem(key, JSON.stringify(sanitize(items)));
  } catch {
    // quota exceeded or private browsing — ignore
  }
}

export function clearCache(query: Parameters<typeof cacheKey>[0]): void {
  const key = cacheKey(query);
  if (!key) return;
  try {
    localStorage.removeItem(key);
  } catch {
    // ignore
  }
}
