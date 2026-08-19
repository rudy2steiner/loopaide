import { agentIoSummary, type AgentIoEvent } from "./agentIo";

/** Parent should GET `/api/agent-io`. This panel is presentational only. */

export function AgentIoPanel({
  events,
  taskId,
}: {
  events: AgentIoEvent[];
  taskId?: string | null;
}) {
  return (
    <section className="agent-io-panel">
      <header className="agent-io-head">
        <span>Agent I/O</span>
        {taskId ? <span className="muted">{taskId}</span> : null}
      </header>
      <ul className="agent-io-list">
        {events.map((event, i) => (
          <li key={`${event.requestId ?? "event"}-${i}`} className="agent-io-event">
            <div className="agent-io-meta">
              <span>{event.event}</span>
              {event.requestId ? <span>{event.requestId}</span> : null}
              {event.sessionId ? <span>{event.sessionId}</span> : null}
              <span className="muted">{agentIoSummary(event)}</span>
            </div>
            {event.input != null && event.input !== "" ? (
              <pre className="agent-io-body">{event.input}</pre>
            ) : null}
            {event.output != null && event.output !== "" ? (
              <pre className="agent-io-body">{event.output}</pre>
            ) : null}
          </li>
        ))}
      </ul>
    </section>
  );
}
