export function nativeSessionId(workerId?: string | null): string | null {
  if (workerId == null) return null;
  const trimmed = workerId.trim();
  const colon = trimmed.indexOf(":");
  // Legacy sessions may store the native id without a kind prefix.
  if (colon < 0) return trimmed || null;
  const native = trimmed.slice(colon + 1).trim();
  return native || null;
}
