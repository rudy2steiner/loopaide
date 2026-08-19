import { describe, expect, it } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { ModelPicker } from "./ModelPicker";

const noop = () => undefined;

describe("ModelPicker", () => {
  it("opens a grouped searchable menu instead of a native select", () => {
    const html = renderToStaticMarkup(
      createElement(ModelPicker, {
        family: "auto",
        effort: "",
        onFamily: noop,
        onEffort: noop,
        defaultOpen: true,
      }),
    );

    expect(html).toContain("composer-model-menu");
    expect(html).toContain("搜索模型");
    expect(html).toContain("Cursor 模型");
    expect(html).toContain("其他");
    expect(html).toContain("GPT-5.6 Sol");
    expect(html).toContain("Gemini 3.1 Pro");
    expect(html).toContain("Fable 5");
    expect(html).toContain(">Opus 5<");
    expect(html).not.toContain("Opus 5 Thinking");
    expect(html).not.toContain("<select");
    expect(html).not.toContain("composer-effort");
  });

  it("keeps effort chips inside the open menu for the selected family", () => {
    const html = renderToStaticMarkup(
      createElement(ModelPicker, {
        family: "cursor-grok-4.6",
        effort: "high",
        onFamily: noop,
        onEffort: noop,
        defaultOpen: true,
      }),
    );

    expect(html).toContain("composer-model-effort");
    expect(html).toContain("Low");
    expect(html).toContain("Extra High");
    expect(html).not.toContain("低");
  });

  it("hides effort chips when the selected family has none", () => {
    const html = renderToStaticMarkup(
      createElement(ModelPicker, {
        family: "auto",
        effort: "",
        onFamily: noop,
        onEffort: noop,
        defaultOpen: true,
      }),
    );

    expect(html).not.toContain("composer-model-effort");
  });
});
