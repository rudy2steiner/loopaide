import { describe, expect, it, vi } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import App, { shouldSwitchSession } from "./App";
import { ChatPage, sidebarSessions } from "./ChatPage";

vi.mock("./ShellTerminal", () => ({
  useLocalTerminal: () => ({
    open: false,
    panel: null,
    toggle: () => undefined,
    paste: () => undefined,
    openAt: () => undefined,
  }),
}));

const noop = () => undefined;

describe("first-level Chat page", () => {
  it("switches workers when the selected agent kind differs", () => {
    expect(shouldSwitchSession({ workerId: "cursor:s1", kind: "cursor" }, "codex")).toBe(true);
    expect(shouldSwitchSession({ workerId: "cursor:s1", kind: "cursor" }, "cursor")).toBe(false);
    expect(shouldSwitchSession(null, "codex")).toBe(false);
  });

  it("App lands on 聊天 with 新对话, Workspaces, and a plain composer", () => {
    const html = renderToStaticMarkup(createElement(App));
    expect(html).toContain("新对话");
    expect(html).toContain("theme-violet");
    expect(html).toContain("Workspaces");
    expect(html).toContain("聊天");
    expect(html).toContain("循环");
    expect(html).toContain("总览");
    expect(html).toContain("composer");
    expect(html).toContain("选择工作区");
    expect(html).toContain("chat-landing");
    expect(html).toContain("landing-mist");
    expect(html).toContain("composer-mode-select");
    expect(html).toContain("workspace-slot");
    expect(html.indexOf('class="workspace-slot"')).toBeGreaterThan(html.indexOf('<form class="composer"'));
    expect(html.indexOf('class="workspace-slot"')).toBeLessThan(html.indexOf('class="composer-mode-select"'));
    expect(html).not.toContain("尚未绑定");
    expect(html).not.toContain('class="chat-head"');
    expect(html).not.toContain("历史任务");
    expect(html).not.toContain("ide-split");
    expect(html).not.toContain("shell-ide");
    expect(html).not.toContain("chat-main");
    expect(html).not.toContain("right-panel");
    expect(html).not.toContain('class="h1">总览');
  });

  it("keeps ordinary chat until a work dir is selected", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPage, {
        session: {
          workerId: "cursor:sess-0",
          kind: "cursor",
          cwd: "",
          title: "闲聊",
        },
        cwd: "",
        agents: [{ kind: "cursor", discovered: true }],
        kind: "cursor",
        onKind: noop,
        onNotice: noop,
      }),
    );
    expect(html).toContain("composer");
    expect(html).toContain("选择工作区");
    expect(html).toContain("chat-plain");
    expect(html).toContain("chat-card-landing");
    expect(html).not.toContain("ide-split");
    expect(html).not.toContain("file-tab");
    expect(html).not.toContain("尚未绑定");
    expect(html).not.toContain('class="chat-head"');
    expect(html.split('aria-label="Agent"').length - 1).toBe(1);
  });

  it("renders the existing workspace | Chat split without loop Apply", () => {
    const html = renderToStaticMarkup(
      createElement(ChatPage, {
        session: {
          workerId: "cursor:sess-1",
          kind: "cursor",
          cwd: "/tmp/proj",
          title: "做可视化",
          activity: "等待用户回答：你希望可视化哪些内容？",
        },
        cwd: "/tmp/proj",
        agents: [{ kind: "cursor", discovered: true }],
        kind: "cursor",
        onKind: noop,
        onNotice: noop,
      }),
    );
    expect(html).toContain("ide-split");
    expect(html).toContain("ide-main");
    expect(html).toContain("ide-chat");
    expect(html).toContain("工作区");
    expect(html).toContain("composer");
    expect(html).not.toContain("Apply");
    expect(html).not.toContain("agent-status-list");
    expect(html).not.toContain("chat-main");
    expect(html).not.toContain("right-panel");
  });

  it("maps session history through sessionStatusRows for sidebar blocked+activity", () => {
    const rows = sidebarSessions([
      {
        workerId: "cursor:s1",
        kind: "cursor",
        cwd: "/tmp/a",
        title: "可视化讨论",
        activity: "等待用户回答：你希望可视化哪些内容？",
      },
      {
        workerId: "cursor:s2",
        kind: "codex",
        cwd: "/tmp/b",
        title: "",
        activity: "Reading src/App.tsx",
      },
    ]);
    expect(rows).toEqual([
      {
        id: "cursor:s1",
        title: "可视化讨论",
        activity: "等待用户回答：你希望可视化哪些内容？",
        blocked: true,
        cwd: "/tmp/a",
      },
      {
        id: "cursor:s2",
        title: "新对话",
        activity: "Reading src/App.tsx",
        blocked: false,
        cwd: "/tmp/b",
      },
    ]);
  });
});
