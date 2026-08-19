## ADDED Requirements

### Requirement: Multiple loops each with their own main session
The system SHALL persist many loops. Each loop MUST have a unique `id`, non-empty `goal`, `createdAt`, `status`, `mainKind`, `mainAgent`, `mainAgentBin`, `mainWorkerId` (empty until that loop's main session is launched), `mainControl`, `defaultSubAgent`, and `tasks[]` in `$LOOP_HOME/loops/<id>/state.json`. `$LOOP_HOME/index.json` MUST store `currentLoopId` and `loopIds`. Two loops MUST NOT share a `mainWorkerId`. Creating a loop MUST NOT succeed without a selected `mainAgent` for that loop. There is no required user-facing `init` command.

`plan "<goal>"` with no loops MUST create the first loop and its main session. Plain `plan` MUST resume the current loop. `plan --new "<goal>"` MUST create another loop with a **new** main session and MUST NOT archive or stop existing loops. `ls` MUST list all non-archived loops. `use <id>` MUST set `currentLoopId`. `archive <id>` MUST move that loop directory to `$LOOP_HOME/archive/`.

#### Scenario: First plan creates a loop
- **WHEN** 用户执行 `loopaide plan "盯 Cursor 和 Codex 把测试补齐"` 且尚无 loop
- **THEN** 系统 MUST 写入该 loop，`goal` 为该字符串，选定主 agent，拉起该 loop 自己的主 session

#### Scenario: Plan without any agent CLI
- **WHEN** 本机未发现任何支持的 agent CLI 且用户 `plan "x"`
- **THEN** 系统 MUST 拒绝创建 loop

#### Scenario: New loop keeps the old one
- **WHEN** 已有 loop 时用户执行 `loopaide plan --new "另一个目标"`
- **THEN** 系统 MUST 新建 loop 和新的主 session，旧 loop MUST 仍在 `loopIds` 里且其 `mainWorkerId` 不变

#### Scenario: Plain plan does not create a second brain
- **WHEN** 已有 current loop 时用户执行 `loopaide plan` 且不带 `--new`
- **THEN** 系统 MUST resume 当前 loop 的主 session，不得新开主 session

#### Scenario: Plan without a goal cannot create a loop
- **WHEN** 尚无 loop 且用户执行 `loopaide plan` 未提供 goal
- **THEN** 系统 MUST 非 0 退出并要求 `loopaide plan "<goal>"`

#### Scenario: Two loops have distinct main sessions
- **WHEN** loop A 的 `mainWorkerId` 为 `cursor:aaa` 且用户 `plan --new "第二摊"`
- **THEN** 新 loop 的 `mainWorkerId` MUST 不是 `cursor:aaa`

#### Scenario: List shows every live loop
- **WHEN** Store 里有两个未归档 loop 且用户执行 `loopaide ls`
- **THEN** 输出 MUST 包含这两个 id 与各自 goal，不得只打印 current

### Requirement: Tasks can be added to the active loop
The system SHALL add a task with unique `id`, non-empty `title`, optional `prompt` and `cwd`, `assignee` equal to `loop.defaultSubAgent` unless the user passes an explicit assignee, `workerId` null, `control` `harness`, `dependsOn` default `[]`, and `status` `pending`. Adding a task MUST fail if there is no active loop. `assignee` MUST be a subagent kind; it MUST NOT imply the main agent session will execute the task. A loop MUST persist `maxRunning` (default 4).

#### Scenario: Add a task
- **WHEN** 活动 loop 存在且用户执行 `loopaide add "给登录补单测"`
- **THEN** 系统 MUST 追加一条 `pending` 任务，title 为该字符串，`assignee` 为 `defaultSubAgent` 而不是主 agent session

#### Scenario: Add without a loop
- **WHEN** 没有活动 loop 时用户 `add` 任务
- **THEN** 系统 MUST 拒绝并提示先 `loopaide plan "<goal>"`

### Requirement: Main agent can change without rewriting tasks
`main` MUST set `loop.mainAgent` and `loop.mainAgentBin` to a discovered kind. It MUST NOT change existing tasks' `assignee`. Unknown or undiscovered kinds MUST be rejected.

#### Scenario: Switch main agent
- **WHEN** 活动 loop `mainAgent=cursor` 且已有任务 `assignee=cursor`，用户执行 `loopaide main codex`
- **THEN** loop `mainAgent` MUST 为 `codex`，已有任务 assignee MUST 仍为 `cursor`

### Requirement: Tasks can be assigned to a registered subagent
`assign` MUST set `assignee` to a `SubAgent` kind that is registered and `selectableAsSub`. It MUST NOT invent a `workerId`. Unknown task ids or unknown kinds MUST be rejected.

#### Scenario: Assign Codex
- **WHEN** 用户对存在的任务执行 `loopaide assign t1 codex`
- **THEN** 该任务 `assignee` MUST 为 `codex`，`workerId` 仍为空直到 bind 或 kick 自动绑定

#### Scenario: Assign unknown kind
- **WHEN** 用户 `loopaide assign t1 claude` 且 registry 没有 `claude`
- **THEN** 系统 MUST 拒绝，任务 `assignee` 不变

### Requirement: Tasks can be bound to an observed worker
`bind` MUST set `workerId` to `<kind>:<nativeSessionId>` as produced by that kind's `SubAgent`. Cursor ids are cursor-agent CLI chat ids, not IDE transcript ids. If `assignee` is empty, bind MUST set `assignee` from the worker kind. Binding a worker whose kind differs from `assignee` MUST be rejected. Binding `loop.mainWorkerId` to any task MUST be rejected.

#### Scenario: Bind matching source
- **WHEN** 任务 `assignee=cursor` 且用户 bind `cursor:abc`
- **THEN** 任务 `workerId` MUST 为 `cursor:abc`

#### Scenario: Reject cross-source bind
- **WHEN** 任务 `assignee=codex` 且用户 bind `cursor:abc`
- **THEN** 系统 MUST 拒绝绑定

#### Scenario: Reject binding the main session
- **WHEN** `loop.mainWorkerId` 为 `cursor:aaa` 且用户 bind 任务到 `cursor:aaa`
- **THEN** 系统 MUST 拒绝，并说明主 agent 不能当 subagent

### Requirement: User-marked terminal states are sticky
`done` and `fail` MUST set task `status` to `done` or `failed`. Observation MUST NOT overwrite these terminal states.

#### Scenario: Mark done
- **WHEN** 用户执行 `loopaide done t1`
- **THEN** 任务 status MUST 为 `done`，后续观察不得改回 `running`

### Requirement: Human takeover is exclusive of harness control
Each task MUST have `control` of `harness` (default) or `human`. The loop MUST have `mainControl` of `harness` (default) or `human`. Attach of a task MUST set that task `control=human`. Attach of the main agent MUST set `loop.mainControl=human`. Detach or PTY close MUST set the corresponding control back to `harness` without clearing `workerId` / `mainWorkerId`. Binding a task to `loop.mainWorkerId` MUST still be rejected.

#### Scenario: Attach marks human control
- **WHEN** 用户对已 bind 任务执行接管
- **THEN** 该任务 `control` MUST 为 `human`

#### Scenario: Attach main marks mainControl
- **WHEN** 用户在主 agent 页打开终端接管
- **THEN** `loop.mainControl` MUST 为 `human`，`mainWorkerId` MUST 仍在

#### Scenario: Detach returns control
- **WHEN** 任务 `control=human` 且用户结束接管
- **THEN** `control` MUST 回到 `harness`，`workerId` MUST 仍在

### Requirement: Loop completion is derived from tasks
Loop `status` MUST be `done` if and only if the task list is non-empty and every task is `done`. If any task is `failed` or `stuck`, loop status MUST be `blocked`. Otherwise it MUST be `running`. An empty task list MUST keep loop `status` `running`.

#### Scenario: All tasks done
- **WHEN** 活动 loop 有 3 个任务且全部为 `done`
- **THEN** loop `status` MUST 为 `done`

#### Scenario: One stuck task
- **WHEN** 至少一个任务为 `stuck` 且没有 `failed`，其余为 `done` 或 `running`
- **THEN** loop `status` MUST 为 `blocked`

### Requirement: Store interface is the source of truth
All CLI and web writes MUST go through a `Store` interface (create/get/put/list/archive loops, current id, append/read chat, append logs). Orchestrator and worker code MUST NOT read or write `$LOOP_HOME` paths directly. The v1 implementation MUST be a file store using atomic `index.json` / `loops/<id>/state.json` writes (temp + rename) serialized with a file lock. Chat and stream logs MUST be append-only via the same interface, not embedded in loop state. `index.json` MUST include `"version": 1`. A later SQLite (or other) implementation MUST preserve the same loop/task semantics.

#### Scenario: Concurrent-safe write
- **WHEN** CLI `add` 与 Web `POST /api/add` 先后写入同一 loop
- **THEN** 两次新增任务 MUST 都在，文档不得截断损坏

#### Scenario: Callers do not depend on files
- **WHEN** 后续替换为另一种 `Store` 实现
- **THEN** orchestrator / workers / HTTP 路由 MUST 不需要改路径拼接或 jsonl 读写
