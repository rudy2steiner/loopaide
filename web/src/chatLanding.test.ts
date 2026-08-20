import { describe, expect, it } from "vitest";
import { LANDING_PROMPTS, landingGreeting, showLandingIntro } from "./chatLanding";

describe("landingGreeting", () => {
  it("uses morning / afternoon / evening cutovers", () => {
    expect(landingGreeting(new Date("2026-08-19T08:00:00"))).toBe("早上好，要做什么？");
    expect(landingGreeting(new Date("2026-08-19T15:00:00"))).toBe("下午好，要做什么？");
    expect(landingGreeting(new Date("2026-08-19T21:00:00"))).toBe("晚上好，要做什么？");
    expect(landingGreeting(new Date("2026-08-19T02:00:00"))).toBe("晚上好，要做什么？");
  });
});

describe("showLandingIntro", () => {
  it("only shows on a blank draft", () => {
    expect(showLandingIntro({ draft: "" })).toBe(true);
    expect(showLandingIntro({ draft: "  " })).toBe(true);
    expect(showLandingIntro({ draft: "修一个报错" })).toBe(false);
    expect(showLandingIntro({ workerId: "cursor:s1", draft: "" })).toBe(false);
  });
});

describe("LANDING_PROMPTS", () => {
  it("offers short chips that fill a longer prompt", () => {
    expect(LANDING_PROMPTS.map((item) => item.label)).toEqual([
      "解释这个仓库",
      "修一个报错",
      "写一段提交说明",
    ]);
    expect(LANDING_PROMPTS.every((item) => item.prompt.length > item.label.length)).toBe(true);
  });
});
