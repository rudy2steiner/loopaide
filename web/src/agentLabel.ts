export function agentLabel(kind?: string): string {
  const k = kind?.trim() || "";
  if (k === "cli-cursor" || k === "cursor") return "Cursor";
  if (k === "cli-codex" || k === "codex") return "Codex";
  if (k === "cli-qodercli" || k === "qodercli") return "Qoder";
  return k;
}
