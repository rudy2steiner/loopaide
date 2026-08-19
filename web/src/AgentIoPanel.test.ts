import { describe, expect, it } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { AgentIoPanel } from "./AgentIoPanel";

describe("AgentIoPanel", () => {
  it("renders event type requestId sessionId and truncated bodies", () => {
    const html = renderToStaticMarkup(
      createElement(AgentIoPanel, {
        events: [
          {
            event: "agent.input",
            requestId: "req-1",
            sessionId: "native-7",
            mode: "plan",
            inputChars: 12,
            input: "hello prompt",
            truncated: false,
          },
          {
            event: "agent.output",
            requestId: "req-1",
            sessionId: "native-7",
            status: "success",
            durationMs: 40,
            output: "agent reply",
            truncated: true,
          },
        ],
      }),
    );

    expect(html).toContain("agent.input");
    expect(html).toContain("agent.output");
    expect(html).toContain("req-1");
    expect(html).toContain("native-7");
    expect(html).toContain("hello prompt");
    expect(html).toContain("agent reply");
  });

  it("shows optional taskId filter in the heading", () => {
    const html = renderToStaticMarkup(
      createElement(AgentIoPanel, {
        events: [],
        taskId: "main",
      }),
    );

    expect(html).toContain("main");
  });
});
