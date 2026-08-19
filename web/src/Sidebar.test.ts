import { describe, expect, it } from "vitest";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { Sidebar, TaskMenu, groupWorkspaces, sortWorkspaceGroups } from "./Sidebar";

const noop = () => undefined;

describe("Sidebar", () => {
  it("renders new chat, first-level nav, and history section", () => {
    const html = renderToStaticMarkup(
      createElement(Sidebar, {
        page: "chat",
        sessions: [],
        activeId: "",
        onNew: noop,
        onNav: noop,
        onSelectSession: noop,
      }),
    );

    expect(html).toContain("新对话");
    expect(html).toContain("Workspaces");
    expect(html).not.toContain("历史任务");
    expect(html).toContain("聊天");
    expect(html).toContain("循环");
    expect(html).toContain("总览");
    expect(html).toContain("new-task-btn");
    expect(html).toContain("nav-item active");
  });

  it("adds blocked class and activity detail when a session is blocked", () => {
    const html = renderToStaticMarkup(
      createElement(Sidebar, {
        page: "loops",
        sessions: [
          {
            id: "s1",
            title: "可视化需求",
            activity: "等待用户回答：你希望可视化哪些内容？",
            blocked: true,
          },
          { id: "s2", title: "另一条会话", activity: "进行中", blocked: false },
        ],
        activeId: "s2",
        onNew: noop,
        onNav: noop,
        onSelectSession: noop,
      }),
    );

    expect(html).toContain("Workspaces");
    expect(html).not.toContain("历史任务");
    expect(html).toContain("可视化需求");
    expect(html).toContain("另一条会话");
    expect(html).toContain("blocked");
    expect(html).toContain("dot yellow");
    expect(html).toContain("等待用户回答：你希望可视化哪些内容？");
    expect(html).toContain("task-item active");
    expect(html).not.toContain("task-pin");
  });

  it("renders rename and delete in the history context menu, without pin", () => {
    const html = renderToStaticMarkup(
      createElement(TaskMenu, {
        x: 12,
        y: 40,
        onRename: noop,
        onDelete: noop,
      }),
    );

    expect(html).toContain("task-menu");
    expect(html).toContain("重命名");
    expect(html).toContain("删除");
    expect(html).toContain("task-menu-item danger");
    expect(html).not.toContain("置顶");
    expect(html).not.toContain("task-pin");
  });

  it("groups selected work dirs under Workspaces and leaves bare chats ungrouped", () => {
    expect(
      groupWorkspaces([
        { id: "c1", title: "闲聊", activity: "", blocked: false },
        { id: "w1", title: "改登录", activity: "", blocked: false, cwd: "/tmp/loop" },
        { id: "w2", title: "补测试", activity: "进行中", blocked: false, cwd: "/tmp/loop" },
        { id: "w3", title: "修图", activity: "", blocked: true, cwd: "/tmp/imageol" },
      ]),
    ).toEqual({
      chats: [{ id: "c1", title: "闲聊", activity: "", blocked: false }],
      workspaces: [
        {
          cwd: "/tmp/loop",
          name: "loop",
          sessions: [
            { id: "w1", title: "改登录", activity: "", blocked: false, cwd: "/tmp/loop" },
            { id: "w2", title: "补测试", activity: "进行中", blocked: false, cwd: "/tmp/loop" },
          ],
        },
        {
          cwd: "/tmp/imageol",
          name: "imageol",
          sessions: [{ id: "w3", title: "修图", activity: "", blocked: true, cwd: "/tmp/imageol" }],
        },
      ],
    });

    const html = renderToStaticMarkup(
      createElement(Sidebar, {
        page: "chat",
        sessions: [
          { id: "c1", title: "闲聊", activity: "", blocked: false },
          { id: "w1", title: "改登录", activity: "", blocked: false, cwd: "/tmp/loop" },
        ],
        activeId: "w1",
        onNew: noop,
        onNav: noop,
        onSelectSession: noop,
      }),
    );
    expect(html).toContain("Workspaces");
    expect(html).toContain("闲聊");
    expect(html).toContain("loop");
    expect(html).toContain("改登录");
    expect(html).toContain("ws-group");
  });

  it("sorts pinned workspaces before unpinned workspaces", () => {
    const groups = [
      { cwd: "/tmp/one", name: "one", sessions: [] },
      { cwd: "/tmp/two", name: "two", sessions: [] },
      { cwd: "/tmp/three", name: "three", sessions: [] },
    ];
    expect(sortWorkspaceGroups(groups, ["/tmp/three", "/tmp/one"]).map((item) => item.cwd)).toEqual([
      "/tmp/three",
      "/tmp/one",
      "/tmp/two",
    ]);
  });
});
