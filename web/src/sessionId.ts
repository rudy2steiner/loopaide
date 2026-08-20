export function nativeSessionId(workerId?: string | null): string | null {
  if (workerId == null) return null;
  const trimmed = workerId.trim();
  const colon = trimmed.indexOf(":");
  // Legacy sessions may store the native id without a kind prefix.
  if (colon < 0) return trimmed || null;
  const native = trimmed.slice(colon + 1).trim();
  return native || null;
}

export function sessionIdFromSearch(search: string): string | null {
  const value = new URLSearchParams(search).get("sessionId")?.trim();
  return value || null;
}

export function urlWithSessionId(href: string, sessionId: string | null): string {
  const url = new URL(href, "http://loopaide.local");
  if (sessionId) url.searchParams.set("sessionId", sessionId);
  else url.searchParams.delete("sessionId");
  return `${url.pathname}${url.search}${url.hash}`;
}

export function sessionFromList<T extends { workerId: string; pending?: string }>(sessions: T[], sessionId: string | null): T | null {
  if (!sessionId) return null;
  return sessions.find(
    (session) => nativeSessionId(session.workerId) === sessionId || session.pending?.trim() === sessionId,
  ) ?? null;
}

export function urlWithWorkerSession(href: string, workerId: string | null): string {
  return urlWithSessionId(href, nativeSessionId(workerId));
}
