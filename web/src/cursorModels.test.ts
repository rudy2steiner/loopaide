import { describe, expect, it } from "vitest";
import {
  effortChoices,
  groupedFamilies,
  MODEL_FAMILIES,
  resolveModelId,
} from "./cursorModels";

describe("MODEL_FAMILIES", () => {
  it("lists Cursor IDE default families with CLI ids", () => {
    expect(MODEL_FAMILIES.map((row) => [row.id, row.label, row.group])).toEqual([
      ["auto", "Auto", "cursor"],
      ["composer-2.5", "Composer 2.5", "cursor"],
      ["cursor-grok-4.6", "Grok 4.6", "cursor"],
      ["gpt-5.6-sol", "GPT-5.6 Sol", "other"],
      ["claude-opus-5-thinking", "Opus 5", "other"],
      ["gemini-3.1-pro", "Gemini 3.1 Pro", "other"],
      ["claude-fable-5", "Fable 5", "other"],
      ["gpt-5.3-codex", "Codex 5.3", "other"],
    ]);
  });
});

describe("resolveModelId", () => {
  it("passes the explicit CLI Auto route", () => {
    expect(resolveModelId("auto", "high")).toBe("auto");
    expect(resolveModelId("", "low")).toBe("");
  });

  it("uses current Cursor ids, not the old grok-4.6 / composer-2 / gpt-5 slugs", () => {
    expect(resolveModelId("composer-2.5", "")).toBe("composer-2.5");
    expect(resolveModelId("cursor-grok-4.6", "high")).toBe("cursor-grok-4.6-high");
    expect(resolveModelId("cursor-grok-4.6", "low")).toBe("cursor-grok-4.6-low");
    expect(resolveModelId("gpt-5.3-codex", "")).toBe("gpt-5.3-codex");
    expect(resolveModelId("gpt-5.3-codex", "high")).toBe("gpt-5.3-codex-high");
    expect(resolveModelId("claude-opus-5-thinking", "high")).toBe("claude-opus-5-thinking-high");
    expect(resolveModelId("gpt-5.6-sol", "medium")).toBe("gpt-5.6-sol-medium");
    expect(resolveModelId("gemini-3.1-pro", "")).toBe("gemini-3.1-pro");
    expect(resolveModelId("claude-fable-5", "high")).toBe("claude-fable-5-high");
    expect(resolveModelId("cursor-grok-4.6", "high")).not.toBe("grok-4.6");
    expect(resolveModelId("composer-2.5", "")).not.toBe("composer-2");
  });

  it("falls back to the family default effort", () => {
    expect(resolveModelId("cursor-grok-4.6", "")).toBe("cursor-grok-4.6-high");
    expect(resolveModelId("cursor-grok-4.6", "nope")).toBe("cursor-grok-4.6-high");
    expect(resolveModelId("gpt-5.6-sol", "")).toBe("gpt-5.6-sol-medium");
  });
});

describe("effortChoices", () => {
  it("hides thinking for Auto, Composer, and Gemini", () => {
    expect(effortChoices("auto")).toEqual([]);
    expect(effortChoices("composer-2.5")).toEqual([]);
    expect(effortChoices("gemini-3.1-pro")).toEqual([]);
  });

  it("lists English thinking labels for Grok", () => {
    expect(effortChoices("cursor-grok-4.6").map((row) => row.id)).toEqual(["low", "medium", "high", "xhigh"]);
    expect(effortChoices("cursor-grok-4.6").map((row) => row.label)).toEqual([
      "Low",
      "Medium",
      "High",
      "Extra High",
    ]);
  });
});

describe("groupedFamilies", () => {
  it("splits Cursor models from the rest", () => {
    const groups = groupedFamilies("");
    expect(groups.map((group) => [group.label, group.items.map((item) => item.label)])).toEqual([
      ["Cursor 模型", ["Auto", "Composer 2.5", "Grok 4.6"]],
      ["其他", ["GPT-5.6 Sol", "Opus 5", "Gemini 3.1 Pro", "Fable 5", "Codex 5.3"]],
    ]);
  });

  it("filters by label", () => {
    const groups = groupedFamilies("sol");
    expect(groups).toHaveLength(1);
    expect(groups[0].items.map((item) => item.label)).toEqual(["GPT-5.6 Sol"]);
  });
});
