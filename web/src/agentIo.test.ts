import { describe, expect, it } from "vitest";
import { agentIoSummary } from "./agentIo";

describe("agentIoSummary", () => {
  it("summarizes input as mode sessionId inputChars", () => {
    expect(
      agentIoSummary({
        event: "agent.input",
        mode: "plan",
        sessionId: "native-7",
        inputChars: 17,
      }),
    ).toBe("plan native-7 17");
  });

  it("summarizes output as status duration", () => {
    expect(
      agentIoSummary({
        event: "agent.output",
        status: "success",
        durationMs: 1250,
      }),
    ).toBe("success 1250ms");
  });
});
