export type AgentIoEvent = {
  event?: string;
  requestId?: string | null;
  sessionId?: string | null;
  mode?: string | null;
  inputChars?: number;
  input?: string;
  output?: string;
  status?: string | null;
  durationMs?: number;
  truncated?: boolean;
  taskId?: string | null;
};

export function agentIoSummary(event: AgentIoEvent): string {
  if (event.event === "agent.output") {
    const duration = event.durationMs == null ? "" : `${event.durationMs}ms`;
    return [event.status ?? "", duration].filter(Boolean).join(" ");
  }
  return [event.mode ?? "", event.sessionId ?? "", event.inputChars ?? ""]
    .filter((part) => part !== "")
    .join(" ");
}
