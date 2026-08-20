import { describe, expect, it, vi } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import App, { NewLoopDialog, shouldSwitchSession } from "./App";
import * as AppModule from "./App";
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
  it("hydrates sessions without waiting for the slower app state", async () => {
    let resolveState: ((value: { loops: never[] }) => void) | undefined;
    let receivedState = false;
    let receivedSessions = false;
    const runAppPoll = (AppModule as unknown as {
      runAppPoll?: (deps: {
        loadState: () => Promise<{ loops: never[] }>;
        loadSessions: () => Promise<{ sessions: never[] }>;
        onState: (value: { loops: never[] }) => void;
        onStateError: (error: unknown) => void;
        onSessions: (value: { sessions: never[] }) => void;
      }) => Promise<void>;
    }).runAppPoll;
    expect(runAppPoll).toBeTypeOf("function");
    if (!runAppPoll) return;

    const completed = runAppPoll({
      loadState: () => new Promise((resolve) => { resolveState = resolve; }),
      loadSessions: async () => ({ sessions: [] }),
      onState: () => { receivedState = true; },
      onStateError: () => undefined,
      onSessions: () => { receivedSessions = true; },
    });
    await Promise.resolve();
    await Promise.resolve();

    expect(receivedSessions).toBe(true);
    expect(receivedState).toBe(false);

    resolveState?.({ loops: [] });
    await completed;
    expect(receivedState).toBe(true);
  });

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
    expect(html).toContain('aria-label="在 Finder 中选择工作区"');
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
    expect(html).toContain("要做什么？");
    expect(html).toContain("选一个工作区，或直接发第一句。");
    expect(html).toContain("解释这个仓库");
    expect(html).toContain("修一个报错");
    expect(html).toContain("写一段提交说明");
    expect(html).not.toContain("LOOP AIDE");
    expect(html).not.toContain("今天想一起做点什么");
    expect(html).not.toContain("chat-landing-kicker");
    expect(html).not.toContain("landing-page-title");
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
    expect(html).toContain("landing-page-title");
    expect(html).toContain("闲聊");
    expect(html).not.toContain("要做什么？");
    expect(html).not.toContain("解释这个仓库");
  });

  it("uses Finder as the primary workspace chooser when creating a loop", () => {
    const html = renderToStaticMarkup(
      createElement(NewLoopDialog, { onClose: noop, onCreated: noop }),
    );

    expect(html).toContain("在 Finder 中选择…");
    expect(html).not.toContain("上级目录");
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
