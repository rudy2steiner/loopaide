import { describe, expect, it } from "vitest";
import {
  detailLoop,
  focusedTask,
  isSpecMode,
  liveAgentTasks,
  agentStatusRows,
  sessionStatusRows,
  needsHuman,
  displayStatus,
  superviseTaskActions,
} from "./loopView";
import type { Loop, Task } from "./api";

describe("spec vs run workspace", () => {
  it("opens run workspace for an applied loop even when spec gaps remain", () => {
    const loop: Loop = {
      id: "452f45b7",
      triggered: true,
      triggerAt: "2026-08-17T18:13:46.810703Z",
      applyReady: false,
      gaps: [
        { code: "missing_criteria", message: "缺少成功标准，请在 spec.md 至少写一条" },
        { code: "missing_prompt", message: "存在缺少 prompt 的 f4/f5 任务" },
      ],
      currentStage: "f4",
      stages: [
        { id: "f1", status: "done" },
        { id: "f2", status: "done" },
        { id: "f3", status: "done" },
        { id: "f4", status: "pending" },
      ],
      tasks: [{ id: "t1", title: "冒烟文档", stage: "f4", status: "failed", prompt: "" }],
    };
    expect(isSpecMode(loop)).toBe(false);
  });

  it("does not enter spec mode while spec.md or prompts are missing", () => {
    expect(isSpecMode({ id: "new", applyReady: false, gaps: [{ code: "missing_criteria" }] })).toBe(false);
    expect(isSpecMode({ id: "new", applyReady: false, gaps: [{ code: "missing_prompt" }] })).toBe(false);
    expect(isSpecMode({ id: "new", currentStage: "f1" })).toBe(false);
  });
});

describe("focused task chat", () => {
  it("does not fall back to the first stage task when focus is main", () => {
    const loop: Loop = {
      id: "l1",
      tasks: [{ id: "t1", title: "冒烟文档", stage: "f4" }],
    };
    expect(focusedTask(loop, "main")).toBeUndefined();
    expect(focusedTask(loop, "t1")?.id).toBe("t1");
  });
});

describe("detail loop selection", () => {
  it("keeps the loop the user selected while a stale poll still names another loop", () => {
    const state = {
      currentLoopId: "old",
      loops: [{ id: "old" }, { id: "selected" }],
    };

    expect(detailLoop(state, "selected")?.id).toBe("selected");
  });
});

describe("live agent tasks", () => {
  it("includes failed agents so Chat can 续跑 them alongside running and stuck", () => {
    const loop: Loop = {
      id: "l1",
      tasks: [
        { id: "running", status: "running" },
        { id: "stuck", status: "stuck" },
        { id: "failed", status: "failed" },
        { id: "done", status: "done" },
        { id: "pending", status: "pending" },
        { id: "queued", status: "pending", queueLength: 2 },
      ],
    };

    expect(liveAgentTasks(loop).map((task) => task.id)).toEqual(["running", "stuck", "failed", "queued"]);
  });
});

describe("agent status rows", () => {
  it("surfaces a waiting main agent even when the chat queue is empty", () => {
    const rows = agentStatusRows({
      id: "l1",
      mainAgent: "cursor",
      activity: "等待用户回答：你希望可视化哪些内容？",
    });
    expect(rows).toEqual([
      {
        id: "main",
        title: "主对话",
        kind: "cursor",
        activity: "等待用户回答：你希望可视化哪些内容？",
        blocked: true,
      },
    ]);
  });

  it("marks a running task blocked while it waits for clarification", () => {
    const rows = agentStatusRows({
      id: "l1",
      tasks: [{ id: "t1", title: "实现登录", status: "running", assignee: "cursor", activity: "等待用户回答" }],
    });
    expect(rows).toEqual([
      {
        id: "t1",
        title: "实现登录",
        kind: "cursor",
        activity: "等待用户回答",
        blocked: true,
      },
    ]);
  });
});

describe("session status rows", () => {
  it("marks session blocked when activity waits for user answer", () => {
    const rows = sessionStatusRows([
      {
        id: "s1",
        title: "可视化讨论",
        kind: "cursor",
        activity: "等待用户回答：你希望可视化哪些内容？",
      },
    ]);
    expect(rows).toEqual([
      {
        id: "s1",
        title: "可视化讨论",
        kind: "cursor",
        activity: "等待用户回答：你希望可视化哪些内容？",
        blocked: true,
      },
    ]);
  });

  it("stays blocked when Ask was skipped but no user reply yet", () => {
    const rows = sessionStatusRows([
      {
        id: "s2",
        activity: "等待用户回答：确认继续？",
        status: "running",
      },
    ]);
    expect(rows[0].blocked).toBe(true);
    expect(rows[0].activity).toBe("等待用户回答：确认继续？");
  });

  it("is not blocked after user reply clears waiting activity", () => {
    const rows = sessionStatusRows([
      {
        id: "s3",
        activity: "Reading src/loopView.ts",
        status: "running",
      },
    ]);
    expect(rows[0].blocked).toBe(false);
    expect(rows[0].activity).toBe("Reading src/loopView.ts");
  });
});

describe("needs human", () => {
  it("includes agents waiting for clarification", () => {
    expect(needsHuman({ id: "l1", activity: "等待用户回答：范围？" })).toBe(true);
    expect(needsHuman({ id: "l1", tasks: [{ id: "t1", activity: "等待用户回答" }] })).toBe(true);
  });
});

describe("display status", () => {
  it("keeps a healthy running loop as 运行中", () => {
    expect(displayStatus({ id: "l1", status: "running" })).toEqual({
      label: "运行中",
      detail: "",
      badge: "blue",
    });
  });

  it("shows waiting instead of 运行中 when the main agent needs confirmation", () => {
    expect(
      displayStatus({
        id: "l1",
        status: "running",
        activity: "等待用户回答：你希望可视化哪些内容？",
      }),
    ).toMatchObject({ label: "等待回答", badge: "yellow" });
  });

  it("shows 任务失败 instead of 阻塞 when a task failed", () => {
    expect(
      displayStatus({
        id: "452f45b7",
        status: "blocked",
        tasks: [{ id: "t1", title: "冒烟文档", status: "failed", lastEvent: "进程退出 1" }],
      }),
    ).toEqual({
      label: "任务失败",
      detail: "冒烟文档 · 进程退出 1",
      badge: "red",
    });
  });

  it("shows 任务卡住 for stuck tasks", () => {
    expect(
      displayStatus({
        id: "l1",
        status: "blocked",
        tasks: [{ id: "t2", title: "实现登录", status: "stuck", activity: "等依赖" }],
      }),
    ).toMatchObject({ label: "任务卡住", badge: "yellow" });
  });

  it("shows 对话排队 when Chat has a pending prompt", () => {
    expect(displayStatus({ id: "l1", status: "running", chatQueueLength: 1 })).toEqual({
      label: "对话排队",
      detail: "Chat 队列未空",
      badge: "purple",
    });
  });
});

describe("supervise task actions", () => {
  const loop: Loop = { id: "l1", mainWorkerId: "alpha:main" };

  it("offers 续跑 and 重绑 for stuck or failed, and 停止 for running or stuck", () => {
    expect(superviseTaskActions(task({ status: "stuck", workerId: "alpha:s1" }), loop)).toEqual({
      resume: true,
      rebind: true,
      stop: true,
      suggestedWorkerId: "alpha:s1",
    });
    expect(superviseTaskActions(task({ status: "failed", workerId: "alpha:s1" }), loop)).toEqual({
      resume: true,
      rebind: true,
      stop: false,
      suggestedWorkerId: "alpha:s1",
    });
    expect(superviseTaskActions(task({ status: "running", workerId: "alpha:s1" }), loop)).toEqual({
      resume: false,
      rebind: false,
      stop: true,
      suggestedWorkerId: "alpha:s1",
    });
  });

  it("hides 续跑 when control is human", () => {
    expect(
      superviseTaskActions(task({ status: "failed", control: "human", workerId: "alpha:s1" }), loop).resume,
    ).toBe(false);
    expect(
      superviseTaskActions(task({ status: "stuck", control: "human", workerId: "alpha:s1" }), loop).resume,
    ).toBe(false);
  });

  it("never suggests the main session as a rebind target", () => {
    const actions = superviseTaskActions(
      task({ status: "stuck", workerId: "alpha:main" }),
      loop,
    );
    expect(actions.rebind).toBe(true);
    expect(actions.suggestedWorkerId).toBe("");
    expect(actions.suggestedWorkerId).not.toBe(loop.mainWorkerId);
  });
});

function task(partial: Partial<Task>): Task {
  return { id: "t1", ...partial };
}
