import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { actingLine, groupActingSteps } from "./actingLine";
import { appendItem, composerAction, enqueueMessage, formatAskAnswer, mergeLoadedItems, removeQueuedMessage, restoreExecutionRows, takeQueuedMessage, unansweredAskActivity } from "./chatItems";
import {
  Bubble,
  ComposerImages,
  CopyActionView,
  FilePicker,
  ChatPanel,
  chatLogQuery,
  chatSendFields,
  ExecutionView,
  SessionChip,
  SessionCopiedHint,
  SkillPicker,
  SkillTextHighlight,
  ToolCardView,
} from "./ChatUi";

describe("chat message presentation", () => {
  it("keeps queued messages FIFO and supports cancellation", () => {
    const first = { id: "q1", text: "first", createdAt: 1 };
    const second = { id: "q2", text: "second", createdAt: 2 };
    const queue = enqueueMessage(enqueueMessage([], first), second);
    expect(takeQueuedMessage(queue)).toEqual({ next: first, rest: [second] });
    expect(removeQueuedMessage(queue, "q1")).toEqual([second]);
  });

  it("uses send action when busy and input has a queued message", () => {
    expect(composerAction(true, true, "继续检查")).toEqual({ kind: "send", disabled: false });
  });
  it("uses one action button that changes from send to stop", () => {
    expect(composerAction(false, false, "")).toEqual({ kind: "send", disabled: true });
    expect(composerAction(false, false, "hello")).toEqual({ kind: "send", disabled: false });
    expect(composerAction(true, true, "")).toEqual({ kind: "stop", disabled: false });
    expect(composerAction(true, false, "")).toEqual({ kind: "stop", disabled: false });
  });

  it("enables send when only images are attached", () => {
    expect(composerAction(false, false, "", true)).toEqual({ kind: "send", disabled: false });
  });

  it("does not treat structured assistant text as proof that files changed", () => {
    const reply = JSON.stringify({
      goal: "Improve the chat",
      tasks: [{ id: "t1", title: "Update UI" }],
      notes: "Draft only; no files were written.",
    });
    const html = renderToStaticMarkup(createElement(Bubble, { role: "assistant", text: reply }));

    expect(html).not.toContain("已更新四件套");
    expect(html).not.toContain("<details");
    expect(html).not.toContain("Draft only; no files were written.");
  });

  it("shows validation gap notices as ordinary assistant text", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, { role: "assistant", text: "仍缺：缺少成功标准，请在 spec.md 至少写一条" }),
    );

    expect(html).toContain("仍缺：缺少成功标准，请在 spec.md 至少写一条");
    expect(html).not.toContain("missing_criteria");
    expect(html).not.toContain("state.json");
    expect(html).not.toContain("events/main.ndjson");
  });

  it("shows copy and edit on sent user bubbles", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, { role: "user", text: "现在有哪些类似的开源项目", onEdit: () => undefined }),
    );
    expect(html).toContain('aria-label="复制"');
    expect(html).toContain('aria-label="编辑"');
    expect(html).toContain("msg-actions");
  });

  it("previews pasted images in the composer", () => {
    const html = renderToStaticMarkup(
      createElement(ComposerImages, {
        images: [{ id: "1", name: "paste.png", previewUrl: "blob:preview" }],
        onRemove: () => undefined,
      }),
    );
    expect(html).toContain("待发送图片");
    expect(html).toContain("blob:preview");
    expect(html).toContain('alt="paste.png"');
    expect(html).toContain('aria-label="移除 paste.png"');
  });

  it("previews attached images on the sent user bubble", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, {
        role: "user",
        text: "看这张图",
        images: [{ url: "blob:sent", name: "paste.png" }],
      }),
    );
    expect(html).toContain("blob:sent");
    expect(html).toContain('alt="paste.png"');
    expect(html).toContain("看这张图");
  });

  it("shows copy on assistant bubbles without edit", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, { role: "assistant", text: "你好", onEdit: () => undefined }),
    );
    expect(html).toContain("msg-actions");
    expect(html).toContain('aria-label="复制"');
    expect(html).not.toContain('aria-label="编辑"');
    expect(html).not.toContain("已复制");
  });

  it("shows 已复制 on the message copy control after a successful copy", () => {
    const html = renderToStaticMarkup(createElement(CopyActionView, { copied: true, onCopy: () => undefined }));
    expect(html).toContain("已复制");
    expect(html).toContain('aria-label="已复制"');
    expect(html).toContain('role="status"');
    expect(html).toContain("copied");
  });

  it("does not show message actions on tool cards", () => {
    const html = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: { role: "tool", text: "Reading", tool: "read", path: "a.ts" },
      }),
    );
    expect(html).not.toContain("msg-actions");
  });

  it("renders markdown in assistant bubbles", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, {
        role: "assistant",
        text: "**已齐**\n\n- `goal.md`\n- 看 src/App.tsx:12",
        onOpenPath: () => undefined,
      }),
    );

    expect(html).toContain("<strong>已齐</strong>");
    expect(html).toContain("<li>");
    expect(html).toContain("<code>goal.md</code>");
    expect(html).toContain("cite-chip");
    expect(html).toContain('title="src/App.tsx"');
    expect(html).toContain("App.tsx:12");
  });

  it("highlights fenced code blocks", () => {
    const html = renderToStaticMarkup(
      createElement(Bubble, {
        role: "assistant",
        text: "```java\nclass Foo {\n  void bar() {}\n}\n```",
      }),
    );

    expect(html).toContain("hljs");
    expect(html).toContain("hljs-keyword");
    expect(html).toContain("language-java");
  });

  it("renders a real file tool event as an openable file card", () => {
    const html = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: { role: "tool", tool: "Write", path: "loopspec/loops/1/goal.md", text: "Writing" },
        onOpenPath: () => undefined,
      }),
    );

    expect(html).toContain("<button");
    expect(html).toContain("loopspec/loops/1/goal.md");
    expect(html).not.toContain("已更新四件套");
  });

  it("splits acting events into a verb plus muted detail", () => {
    expect(actingLine({ tool: "read", path: "src/App.tsx", totalLines: 20 })).toEqual({
      verb: "Read",
      detail: "src/App.tsx L1-20",
      mcp: false,
    });
    expect(actingLine({ tool: "grep", text: "web/dist|static" })).toEqual({
      verb: "Grepped",
      detail: "web/dist|static",
      mcp: false,
    });
    expect(actingLine({ tool: "mcp", text: "Open loopaide web in Chrome" })).toEqual({
      verb: "Open loopaide web in Chrome",
      detail: "",
      mcp: true,
    });
    expect(actingLine({ tool: "askQuestion", text: "你希望可视化哪些内容？", activity: "等待用户回答：你希望可视化哪些内容？" })).toEqual({
      verb: "等待回答",
      detail: "你希望可视化哪些内容？",
      mcp: false,
    });
  });

  it("folds consecutive same-kind acting events into one Cursor-style group", () => {
    const groups = groupActingSteps([
      { tool: "read", path: "web/src/ChatUi.tsx" },
      { tool: "read", path: "web/src/actingLine.ts" },
      { tool: "grep", path: "web/src/ChatUi.tsx", text: "acting" },
      { tool: "glob", text: "web/src/*.ts" },
      { tool: "write", path: "web/src/actingLine.ts" },
    ]);

    expect(groups).toHaveLength(3);
    expect(groups[0]).toMatchObject({
      verb: "Read",
      detail: "ChatUi.tsx, actingLine.ts",
      items: [{ path: "web/src/ChatUi.tsx" }, { path: "web/src/actingLine.ts" }],
    });
    expect(groups[1]).toMatchObject({
      verb: "Explored",
      detail: "1 file, 1 search",
    });
    expect(groups[1].items).toHaveLength(2);
    expect(groups[2]).toMatchObject({ verb: "Wrote", detail: "web/src/actingLine.ts" });
  });

  it("summarizes many reads as a file count", () => {
    const groups = groupActingSteps([
      { tool: "read", path: "a.ts" },
      { tool: "read", path: "b.ts" },
      { tool: "read", path: "c.ts" },
      { tool: "read", path: "d.ts" },
    ]);
    expect(groups).toEqual([
      expect.objectContaining({ verb: "Read", detail: "4 files", items: expect.any(Array) }),
    ]);
    expect(groups[0].items).toHaveLength(4);
  });

  it("renders a Cursor-style AskQuestion card with options", () => {
    const html = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: {
          role: "tool",
          tool: "askQuestion",
          callId: "c-ask",
          text: "你希望可视化哪些内容？",
          questions: [
            {
              id: "viz_scope",
              prompt: "你希望可视化哪些内容？",
              allowMultiple: true,
              options: [
                { id: "dag", label: "任务 DAG（依赖关系图）" },
                { id: "status", label: "任务状态看板" },
              ],
            },
          ],
        },
      }),
    );
    expect(html).toContain("ask-card");
    expect(html).toContain("你希望可视化哪些内容？");
    expect(html).toContain("任务 DAG（依赖关系图）");
    expect(html).toContain("任务状态看板");
    expect(html).toContain("继续");
    expect(html).toContain("ask-option");
    expect(html).toContain('type="checkbox"');
    expect(html).not.toContain("等待回答");
  });

  it("keeps waiting activity until a later user reply", () => {
    const asked = {
      role: "tool",
      tool: "askQuestion",
      text: "你希望可视化哪些内容？",
      activity: "等待用户回答：你希望可视化哪些内容？",
      questions: [{ id: "q1", prompt: "你希望可视化哪些内容？", options: [{ id: "a", label: "A" }] }],
    };
    expect(unansweredAskActivity([asked])).toBe("等待用户回答：你希望可视化哪些内容？");
    expect(unansweredAskActivity([asked, { role: "assistant", text: "先继续" }])).toBe(
      "等待用户回答：你希望可视化哪些内容？",
    );
    expect(
      unansweredAskActivity([asked, { role: "user", text: "我选择 A" }, { role: "assistant", text: "好" }]),
    ).toBe("");
  });

  it("formats AskQuestion selections as the next chat turn", () => {
    expect(
      formatAskAnswer(
        [
          {
            id: "viz_scope",
            prompt: "你希望可视化哪些内容？",
            allowMultiple: true,
            options: [
              { id: "dag", label: "任务 DAG（依赖关系图）" },
              { id: "status", label: "任务状态看板" },
            ],
          },
          {
            id: "skill_ui_context",
            prompt: "skill 选中的效果不好看——你指的是哪里？",
            options: [],
          },
        ],
        {
          viz_scope: { optionIds: ["dag", "status"] },
          skill_ui_context: { text: "输入框下方的控件" },
        },
      ),
    ).toBe(
      [
        "刚才的提问被自动跳过了。我的选择如下：",
        "对提问「你希望可视化哪些内容？」我选择：任务 DAG（依赖关系图）、任务状态看板。",
        "对提问「skill 选中的效果不好看——你指的是哪里？」我的回答：输入框下方的控件",
      ].join("\n"),
    );
    expect(
      formatAskAnswer([{ id: "q1", prompt: "范围？", options: [{ id: "a", label: "A" }] }], {}),
    ).toBeNull();
  });

  it("merges AskQuestion events that share a call id", () => {
    const started = {
      role: "tool",
      tool: "askQuestion",
      callId: "c-ask",
      text: "",
      questions: [{ id: "q1", prompt: "范围？", options: [{ id: "a", label: "A" }] }],
    };
    const skipped = { ...started, skipped: true, type: "tool.completed" };
    expect(appendItem([started], skipped)).toEqual([{ ...started, skipped: true, type: "tool.completed" }]);
  });

  it("merges a skip without call id into the open AskQuestion card", () => {
    const started = {
      role: "tool",
      tool: "askQuestion",
      text: "范围？",
      questions: [{ id: "q1", prompt: "范围？", options: [{ id: "a", label: "A" }] }],
    };
    expect(appendItem([started], { role: "tool", tool: "askQuestion", skipped: true, type: "tool.completed" })).toEqual([
      { ...started, skipped: true, type: "tool.completed" },
    ]);
  });

  it("shows a skip hint on a skipped AskQuestion card", () => {
    const html = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: {
          role: "tool",
          tool: "askQuestion",
          skipped: true,
          questions: [{ id: "q1", prompt: "范围？", options: [{ id: "a", label: "A" }] }],
        },
      }),
    );
    expect(html).toContain("继续");
    expect(html).toContain("<button");
    expect(html).toContain('type="radio"');
    expect(html).not.toMatch(/ask-option[^>]*disabled/);
    expect(html).toContain("作为下一句发给 agent");
    expect(html).not.toContain("选不了");
  });

  it("aligns acting events on a shared icon and text grid", () => {
    const read = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: { role: "tool", tool: "read", path: "vite.config.ts", text: "Reading vite.config.ts", totalLines: 18 },
        onOpenPath: () => undefined,
      }),
    );
    const mcp = renderToStaticMarkup(
      createElement(ToolCardView, {
        event: { role: "tool", tool: "mcp", text: "Open loopaide web in Chrome" },
      }),
    );

    expect(read).toContain("acting-row");
    expect(read).toContain("acting-icon");
    expect(read).toContain("acting-text");
    expect(read).toContain("Read");
    expect(read.indexOf("acting-icon")).toBeLessThan(read.indexOf("acting-text"));
    expect(mcp).toContain("acting-icon");
    expect(mcp).toContain("acting-paperclip");
    expect(mcp).toContain("Open loopaide web in Chrome");
    expect(mcp.indexOf("acting-icon")).toBeLessThan(mcp.indexOf("acting-text"));
    expect(mcp.indexOf("acting-paperclip")).toBeLessThan(mcp.indexOf("acting-text"));
  });

  it("keeps a message sent while history is loading", () => {
    const current = [{ role: "user", text: "hi" }];
    const loaded = [{ role: "assistant", text: "之前的回复" }];

    expect(mergeLoadedItems(current, loaded)).toEqual([...loaded, ...current]);
  });

  it("restores an AskQuestion card from loaded history", () => {
    const loaded = [
      { role: "user", text: "做可视化" },
      {
        role: "tool",
        tool: "askQuestion",
        callId: "c-ask",
        text: "你希望可视化哪些内容？",
        questions: [{ id: "q1", prompt: "你希望可视化哪些内容？", options: [{ id: "a", label: "A" }] }],
      },
      { role: "assistant", text: "请确认范围" },
    ];
    const items = loaded.reduce((acc, item) => appendItem(acc, item), [] as { role: string; text?: string }[]);
    expect(items.some((item) => item.tool === "askQuestion")).toBe(true);
    expect(unansweredAskActivity(items)).toContain("等待用户回答");
  });

  it("dedupes user, tool, and assistant events by id not by text", () => {
    const user = { role: "user", id: "u1", text: "hi" };
    expect(appendItem([user], { role: "user", id: "u1", text: "hi" })).toEqual([user]);
    expect(appendItem([user], { role: "user", id: "u2", text: "hi" })).toEqual([
      user,
      { role: "user", id: "u2", text: "hi" },
    ]);
    const tool = { role: "tool", id: "t1", type: "tool.started", callId: "c-read", tool: "read" };
    expect(appendItem([tool], { ...tool, activity: "Reading a.py" })).toEqual([tool]);
    const live = [{ role: "assistant", id: "a1", text: "已写好" }];
    expect(appendItem(live, { role: "assistant", id: "a1", text: "已写好" })).toEqual(live);
  });

  it("does not duplicate the same tool call from chat SSE and logs/stream", () => {
    const started = {
      role: "tool",
      type: "tool.started",
      callId: "c-read",
      tool: "read",
      path: "a.py",
      activity: "Reading a.py",
    };
    expect(appendItem([started], started)).toEqual([started]);
  });

  it("appends same-id assistant deltas and keeps the longer text on retry fragments", () => {
    const first = appendItem([], { role: "assistant", id: "a1", text: "Hi" });
    const grown = appendItem(first, { role: "assistant", id: "a1", text: " —" });
    expect(grown).toEqual([{ role: "assistant", id: "a1", text: "Hi —" }]);
    const full = appendItem(grown, { role: "assistant", id: "a1", text: "Hi — on?" });
    expect(full).toEqual([{ role: "assistant", id: "a1", text: "Hi — on?" }]);
    expect(appendItem(full, { role: "assistant", id: "a1", text: "Hi" })).toEqual(full);
  });

  it("does not concatenate a replayed full assistant reply onto the live delta", () => {
    const live = [{ role: "assistant", text: "已写好 truncate_number" }];
    expect(appendItem(live, { role: "assistant", text: "已写好 truncate_number" })).toEqual(live);
  });

  it("dedupes an identical assistant replay even when its event id differs", () => {
    const reply = { role: "assistant" as const, id: "live", text: "Hi! What can I help you with?" };
    const live = [reply, { role: "execution" as const, type: "completed", text: "" }];
    expect(appendItem(live, { ...reply, id: "replay" })).toEqual(live);
  });

  it("stops the execution timer when the final reply arrives", () => {
    const current = [
      { role: "user", text: "hi", at: "2026-08-18T09:00:00.000Z" },
      { role: "execution", type: "pending", text: "", startedAt: 1000 },
      { role: "tool", text: "Reading src/App.tsx", path: "src/App.tsx" },
    ];

    expect(appendItem(current, { role: "assistant", text: "你好", at: "1970-01-01T00:00:05.000Z" })).toEqual([
      { role: "user", text: "hi", at: "2026-08-18T09:00:00.000Z" },
      { role: "execution", type: "completed", text: "", startedAt: 1000, finishedAt: 5000 },
      { role: "tool", text: "Reading src/App.tsx", path: "src/App.tsx" },
      { role: "assistant", text: "你好", at: "1970-01-01T00:00:05.000Z" },
    ]);
  });

  it("restores an execution row from persisted message timestamps", () => {
    const history = [
      { role: "user", text: "hi", at: "2026-08-18T09:00:00.000Z" },
      { role: "tool", text: "Writing goal.md", path: "goal.md", at: "2026-08-18T09:00:04.000Z" },
      { role: "assistant", text: "完成", at: "2026-08-18T09:00:12.000Z" },
    ];

    expect(restoreExecutionRows(history)).toEqual([
      history[0],
      {
        role: "execution",
        type: "completed",
        text: "",
        startedAt: Date.parse(history[0].at),
        finishedAt: Date.parse(history[2].at),
      },
      history[1],
      history[2],
    ]);
  });

  it("does not invent a zero-second execution row for legacy timestamps", () => {
    const history = [
      { role: "user", text: "hi", at: "2026-08-18T09:00:12.000Z" },
      { role: "assistant", text: "完成", at: "2026-08-18T09:00:12.000Z" },
    ];

    expect(restoreExecutionRows(history)).toEqual(history);
  });

  it("restores Worked independently for later turns when an earlier turn already has execution", () => {
    const history = [
      { role: "user" as const, text: "第一轮", at: "2026-08-18T09:00:00.000Z" },
      { role: "execution" as const, type: "completed", text: "", startedAt: Date.parse("2026-08-18T09:00:00.000Z"), finishedAt: Date.parse("2026-08-18T09:00:02.000Z") },
      { role: "assistant" as const, text: "完成第一轮", at: "2026-08-18T09:00:02.000Z" },
      { role: "user" as const, text: "第二轮", at: "2026-08-18T09:01:00.000Z" },
      { role: "assistant" as const, text: "完成第二轮", at: "2026-08-18T09:01:04.000Z" },
    ];
    expect(restoreExecutionRows(history).filter((item) => item.role === "execution")).toHaveLength(2);
  });

  it("renders a Cursor-style worked row with expandable file steps", () => {
    const html = renderToStaticMarkup(
      createElement(ExecutionView, {
        event: { role: "execution", type: "completed", text: "", startedAt: 1000, finishedAt: 13000 },
        steps: [{ role: "tool", tool: "Write", path: "goal.md", text: "Writing goal.md" }],
        onOpenPath: () => undefined,
      }),
    );

    expect(html).toContain("<details");
    expect(html).toContain("Worked for 12s");
    expect(html).toContain("goal.md");
    expect(html).not.toContain("正在处理");
    expect(html).toContain("execution-summary");
    expect(html).not.toMatch(/<summary[^>]*class="[^"]*acting-row/);
    expect(html).toContain("acting-row");
    expect(html).toMatch(/<svg class="execution-chevron"/);
    expect(html).not.toContain("⌄");
    expect(html).not.toMatch(/<details[^>]*\sopen/);
  });

  it("collapses consecutive acting steps under one fold inside Worked", () => {
    const html = renderToStaticMarkup(
      createElement(ExecutionView, {
        event: { role: "execution", type: "completed", text: "", startedAt: 1000, finishedAt: 13000 },
        steps: [
          { role: "tool", tool: "read", path: "web/src/ChatUi.tsx" },
          { role: "tool", tool: "read", path: "web/src/actingLine.ts" },
          { role: "tool", tool: "grep", path: "web/src/ChatUi.tsx", text: "acting" },
          { role: "tool", tool: "glob", text: "web/src/*.ts" },
        ],
        onOpenPath: () => undefined,
      }),
    );

    expect(html).toContain("acting-group");
    expect(html).toContain("Read");
    expect(html).toContain("ChatUi.tsx, actingLine.ts");
    expect(html).toContain("Explored");
    expect(html).toContain("1 search");
    expect(html).not.toMatch(/<details[^>]*class="acting-group"[^>]*\sopen/);
  });

  it("keeps the worked-for row open while running", () => {
    const html = renderToStaticMarkup(
      createElement(ExecutionView, {
        event: { role: "execution", type: "pending", text: "", startedAt: 1000 },
        steps: [],
      }),
    );

    expect(html).toMatch(/<details class="execution-row" open/);
    expect(html).toMatch(/<svg class="execution-chevron"/);
    expect(html).toContain("execution-thinking");
    expect(html).not.toContain("⌄");
  });

  it("does not show preparing text after an execution completes", () => {
    const html = renderToStaticMarkup(
      createElement(ExecutionView, {
        event: { role: "execution", type: "completed", text: "", startedAt: 1000, finishedAt: 13000 },
        steps: [],
      }),
    );

    expect(html).not.toContain("Preparing response");
  });
});

describe("session chip", () => {
  it("shows the full native session id without the kind prefix", () => {
    const html = renderToStaticMarkup(
      createElement(SessionChip, { workerId: "cursor:abcdefghijklmnop", kind: "cursor" }),
    );

    expect(html).toContain("abcdefghijklmnop");
    expect(html).toContain("cursor · ");
    expect(html).toContain('class="session-id"');
    expect(html).toContain('aria-label="复制 abcdefghijklmnop"');
    expect(html).not.toMatch(/<button[^>]*class="session-chip"/);
    expect(html).not.toContain("已复制");
    expect(html).not.toContain("cursor:");
    expect(html).not.toContain("…");
  });

  it("shows a visible copied status", () => {
    const html = renderToStaticMarkup(createElement(SessionCopiedHint, { visible: true }));

    expect(html).toContain("已复制");
    expect(html).toContain('role="status"');
  });

  it("shows 尚未绑定 when the worker is unbound", () => {
    const html = renderToStaticMarkup(createElement(SessionChip, { workerId: "", kind: "cursor" }));

    expect(html).toContain("尚未绑定");
    expect(html).not.toContain("cursor:");
  });

  it("pins the main session chip above the transcript", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, {
        loop: { id: "l1", mainAgent: "cursor", mainWorkerId: "cursor:abc-def" },
        onNotice: () => undefined,
      }),
    );
    const chip = html.indexOf("session-chip");
    const messages = html.indexOf("chat-messages");

    expect(html).toContain("abc-def");
    expect(html).toContain("主对话");
    expect(html).not.toContain("cursor:");
    expect(html).toContain("编排 I/O");
    expect(chip).toBeGreaterThanOrEqual(0);
    expect(chip).toBeLessThan(messages);
  });

  it("shows 尚未绑定 in main chat when mainWorkerId is missing", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, {
        loop: { id: "l1", mainAgent: "cursor" },
        onNotice: () => undefined,
      }),
    );

    expect(html).toContain("尚未绑定");
    expect(html).not.toContain("cursor:");
  });

  it("pins the task session chip above AgentLog and keeps head actions", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, {
        loop: { id: "l1" },
        task: { id: "t1", title: "Do thing", assignee: "cursor", workerId: "cursor:thread-1", status: "running" },
        onNotice: () => undefined,
        onSelectMain: () => undefined,
        onMarkDone: () => undefined,
        onMarkFail: () => undefined,
      }),
    );
    const chip = html.indexOf("session-chip");
    const messages = html.indexOf("chat-messages");

    expect(html).toContain("thread-1");
    expect(html).not.toContain("cursor:");
    expect(html).toContain("主对话");
    expect(html).toContain("完成");
    expect(html).toContain("失败");
    expect(chip).toBeGreaterThanOrEqual(0);
    expect(chip).toBeLessThan(messages);
  });
});

describe("file picker", () => {
  it("lists matching workspace files for an @ query", () => {
    const html = renderToStaticMarkup(
      createElement(FilePicker, {
        files: [{ path: "src/Auth.java" }, { path: "README.md" }],
        query: "auth",
        onPick: () => undefined,
      }),
    );
    expect(html).toContain("src/Auth.java");
    expect(html).not.toContain("README.md");
  });

  it("shows empty and no-match states", () => {
    expect(
      renderToStaticMarkup(createElement(FilePicker, { files: [], query: "", onPick: () => undefined })),
    ).toContain("没有工作区文件");
    expect(
      renderToStaticMarkup(
        createElement(FilePicker, { files: [{ path: "a.ts" }], query: "zzz", onPick: () => undefined }),
      ),
    ).toContain("没有匹配的文件");
  });
});

describe("skill picker", () => {
  const skills = [
    {
      id: "1",
      name: "tdd",
      description: "tests first",
      agentKind: "cursor",
      sourcePath: "/r/SKILL.md",
      sourceDir: "/r/.cursor/skills/tdd",
      scope: "workspace",
      conflict: false,
    },
    {
      id: "2",
      name: "dup",
      description: "a",
      agentKind: "cursor",
      sourcePath: "/a",
      sourceDir: "/a",
      scope: "user",
      conflict: true,
    },
  ];

  it("shows name and description only", () => {
    const html = renderToStaticMarkup(
      createElement(SkillPicker, { skills, query: "", onPick: () => undefined }),
    );
    expect(html).toContain("/tdd");
    expect(html).toContain("tests first");
    expect(html).toContain("冲突");
    expect(html).toContain("disabled");
    expect(html).not.toContain("/r/.cursor/skills/tdd");
    expect(html).not.toContain("workspace");
    expect(html).not.toContain("sourceDir");
  });

  it("shows loading, empty, and error states", () => {
    expect(
      renderToStaticMarkup(
        createElement(SkillPicker, { skills: [], query: "", loading: true, onPick: () => undefined }),
      ),
    ).toContain("正在加载");
    expect(
      renderToStaticMarkup(createElement(SkillPicker, { skills: [], query: "zzz", onPick: () => undefined })),
    ).toContain("没有匹配");
    expect(
      renderToStaticMarkup(
        createElement(SkillPicker, { skills: [], query: "", error: "目录失败", onPick: () => undefined }),
      ),
    ).toContain("目录失败");
  });

  it("highlights a selected skill token in the composer", () => {
    const html = renderToStaticMarkup(
      createElement(SkillTextHighlight, {
        text: "/dev-loop-runner 继续",
        skills: [{ ...skills[0], name: "dev-loop-runner" }],
      }),
    );
    expect(html).toContain("skill-token");
    expect(html).toContain("/dev-loop-runner");
    expect(html).toContain("继续");
  });

  it("turns off composer spellcheck so selected skill tokens have no dashed underline", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, { loop: { id: "l1", mainAgent: "cursor" }, onNotice: () => undefined }),
    );
    expect(html.toLowerCase()).toContain('spellcheck="false"');
  });

  it("shows a blocked row when the main agent is waiting for clarification", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, {
        loop: { id: "l1", mainAgent: "cursor", activity: "等待用户回答：你希望可视化哪些内容？" },
        onNotice: () => undefined,
      }),
    );
    expect(html).toContain("等待用户回答：你希望可视化哪些内容？");
    expect(html).toContain("blocked");
    expect(html).toContain("dot yellow");
  });
});

describe("session ChatPanel", () => {
  it("loads session history without subscribing to a second replay stream", () => {
    const src = readFileSync(fileURLToPath(new URL("./ChatUi.tsx", import.meta.url)), "utf8");
    const panel = src.slice(src.indexOf("function ChatPanel("), src.indexOf("export function AgentLog"));
    expect(panel).toContain("if (sessionMode)");
    expect(panel).toContain("getLogs(query)");
  });

  it("loads and sends against workerId without loopId", () => {
    expect(chatLogQuery({ workerId: "cursor:sess-1" })).toEqual({ workerId: "cursor:sess-1" });
    expect(chatLogQuery({ workerId: "cursor:sess-1" })).not.toHaveProperty("loopId");
    expect(chatSendFields({ workerId: "cursor:sess-1", kind: "cursor", cwd: "/tmp/proj" })).toEqual({
      workerId: "cursor:sess-1",
      kind: "cursor",
      cwd: "/tmp/proj",
    });
    expect(chatSendFields({ workerId: "cursor:sess-1", kind: "cursor", cwd: "/tmp/proj" })).not.toHaveProperty(
      "loopId",
    );
  });

  it("keeps loop log queries for LoopDetail", () => {
    expect(chatLogQuery({ loop: { id: "l1" } })).toEqual({ loopId: "l1", target: "main" });
    expect(chatSendFields({ loop: { id: "l1" } })).toEqual({ loopId: "l1" });
  });

  it("renders agent select and composer without duplicating the session list", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, {
        workerId: "cursor:sess-1",
        kind: "cursor",
        cwd: "/tmp/proj",
        agents: [{ kind: "cursor", discovered: true }, { kind: "codex", discovered: true }],
        onKind: () => undefined,
        onNotice: () => undefined,
      }),
    );
    expect(html).toContain('aria-label="Agent"');
    expect(html).toContain("cursor");
    expect(html).toContain("composer");
    expect(html).not.toContain("agent-status-list");
    expect(html).not.toContain("主对话");
    expect(html).not.toContain("Apply");
    expect(html).not.toContain("编排 I/O");
  });

  it("uses the same waiting activity string as sidebar blocked rows", () => {
    const activity = unansweredAskActivity([
      {
        role: "tool",
        tool: "askQuestion",
        text: "你希望可视化哪些内容？",
        activity: "等待用户回答：你希望可视化哪些内容？",
        questions: [{ id: "q1", prompt: "你希望可视化哪些内容？", options: [{ id: "a", label: "A" }] }],
      },
    ]);
    expect(activity).toBe("等待用户回答：你希望可视化哪些内容？");
  });
});

describe("composer model picker", () => {
  it("shows a model trigger without a separate effort select", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, { loop: { id: "l1", mainAgent: "cursor" }, onNotice: () => undefined }),
    );
    expect(html).toContain('aria-label="模型"');
    expect(html).toContain("composer-model");
    expect(html).toContain("Auto");
    expect(html).not.toContain("composer-effort");
    expect(html).not.toContain("Opus 5 Thinking");
    expect(html).not.toContain(">grok-4.6<");
    expect(html).not.toContain(">composer-2<");
    expect(html).not.toContain(">gpt-5<");
  });

  it("uses a native mode select", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPanel, { loop: { id: "l1", mainAgent: "cursor" }, onNotice: () => undefined }),
    );
    expect(html).toContain("composer-mode-select");
    expect(html).toContain('aria-label="对话模式"');
    expect(html).not.toContain('class="composer-mode"');
    expect(html).toContain("Agent");
    expect(html).toContain("Plan");
    expect(html).toContain("Ask");
  });
});
