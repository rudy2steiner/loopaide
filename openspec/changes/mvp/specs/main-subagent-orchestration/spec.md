## ADDED Requirements

### Requirement: Stream terminal outcomes still apply if control is human
When a launched CLI stream reports adapter terminal success, the bound task MUST become `done` even if `control=human`. Adapter terminal failure MUST become `failed` even if `control=human`. Chat UI MUST NOT set `control=human` for send/queue/stop. A process exit 0 without a terminal success event MUST NOT mark the task `failed`/`idle` while `control=human`.

#### Scenario: Result success is scored
- **WHEN** Cursor stream 出现 `type=result` 且非错误
- **THEN** 任务 status MUST 为 `done`，MUST NOT 保持 `pending`

#### Scenario: Stopped run does not fake done
- **WHEN** 用户停掉当前 `-p` 且本轮没有 `result` success
- **THEN** 任务 MUST NOT 被标 `done`；`workerId` MUST 仍在，可再从 Chat UI 发送

### Requirement: Typewriter deltas are display-only
Harness MUST parse Cursor `--stream-partial-output` assistant events for the Chat UI: append text only when `type=assistant`, `timestamp_ms` is present, and `model_call_id` is absent. Duplicate flushes MUST be ignored. `tool_call` started/completed events MUST be forwarded to the Chat UI as tool cards (path, line counts, command summary) and MUST NOT by themselves change task `status`. `result` remains the scoring source.

#### Scenario: Duplicate flush is ignored
- **WHEN** 一条 assistant 事件带 `model_call_id`
- **THEN** Chat UI MUST NOT 再追加该段重复文本

### Requirement: Ready tasks kick as soon as a dependency is done
Whenever a task enters `done` (stream, exit success, or user `done`), the harness MUST run the same ready-kick pass as watch: pending + prompt + harness + deps done + stage gate open, up to `maxRunning`.

#### Scenario: Stream done unblocks dependent
- **WHEN** `t1` 从 stream 变为 `done` 且 `t2.dependsOn=["t1"]` 已 ready 且 `t2` 所在段的前序段已完成
- **THEN** harness MUST spawn `t2` 且 MUST NOT 问主 agent

#### Scenario: Stage gate still blocks a ready dependent
- **WHEN** `t1` 变为 `done`，`t5.stage=f5`、`dependsOn=["t1"]`，但 `f4` 上仍有别的任务未 `done`
- **THEN** harness MUST NOT spawn `t5`

### Requirement: Main agent directly maintains loop Markdown
In spec session, `plan` / `tick` / spec chat MUST load `prompts/loop-spec.txt` together with `main.txt`. The main agent MUST run from the loop workspace with file-write access and MUST directly maintain `goal.md`, `spec.md`, `design.md`, `tasks.md`, `verify.md`, `decisions.md`, and `exit.md` under `loopspec/loops/<loop-id>/`. Before changing the spec graph, each turn MUST read the on-disk four-file spec set first. Its final response MUST be normal user-facing text with a Chinese 已齐/仍缺 summary when relevant; it MUST NOT require a supervisor JSON envelope.

The daemon MUST exclusively own `state.json`, `trigger.json`, PID values, native or formatted session IDs, worker IDs, and task runtime status. The main agent MUST NOT write or invent those values, apply, kick, launch tasks, or place itself as assignee. New pending tasks MUST be launched by the daemon. Changing the prompt of a `stuck` or `failed` task MUST request continuation on its existing session.

Every `tasks.md` entry MUST use `## <id> <title>` followed by `- stage:`, `- assignee:`, `- dependsOn:`, and `- prompt:` with an indented prompt body. Orthogonal work that does not share uncommitted files MUST be separate tasks with empty `dependsOn` so Loop Apply can run them in parallel. Work that would edit the same files MUST be one task, and the graph MUST stay acyclic. The main agent MAY write loop Markdown for technical design, verification, and decisions. It MUST NOT write business code itself. When the user asks for an implementation, even if it was not in the original goal, the main agent MUST update `tasks.md` (and `goal.md` / `spec.md` / `design.md` if needed) so a subagent can do it; it MUST NOT refuse as out of scope or only offer to add a task. Rewriting `goal.md` or `spec.md` still stales `f3`–`f7` without killing processes. After Apply, later main turns MUST NOT keep using the fill-until-apply checklist as if the loop were still unstarted.

#### Scenario: Plan produces staged tasks
- **WHEN** 主 agent 对目标做 spec 轮且前后端可并行
- **THEN** 主 agent MUST 直接更新 `tasks.md` 为至少两条 `stage=f4`、互不 `dependsOn` 的任务，各有 assignee；验收类 MUST 落在 `f5`；普通文本回复 MUST 标明仍缺或已齐

#### Scenario: Plan does not start the loop
- **WHEN** 用户 `loopaide plan "补登录"` 且主 agent 已直接写入带 prompt 的 `f4` 任务
- **THEN** daemon MUST NOT 写 `trigger.json`，MUST NOT kick

#### Scenario: User-requested implementation is delegated
- **WHEN** 用户在 spec chat 或运行态主对话要求实现业务代码，即使它不在原 goal 里
- **THEN** 主 agent MUST 直接更新 `tasks.md` 委派给 subagent，MUST NOT 自己写该业务代码，MUST NOT 以超出当前 loop 范围或超出主 agent 职责拒绝

#### Scenario: Turn does not apply
- **WHEN** spec 已 apply-ready 且用户只是再发一句 spec chat
- **THEN** daemon MUST NOT 写 `trigger.json`，MUST NOT kick，直到用户 Loop Apply
