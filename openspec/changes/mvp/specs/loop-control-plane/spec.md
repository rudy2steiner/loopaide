## ADDED Requirements

### Requirement: Every loop has seven stages
Creating a loop MUST initialise exactly seven stages in order `f1`..`f7` (Goal, Trigger, Discover, Act, Verify, Persist, Exit) and MUST set `round` to 1. Each stage MUST carry `status` (`pending` or `done`) and a `stale` flag. Stages MUST exist even when they hold no tasks. Loading a loop created before this change MUST backfill the seven stages, MUST set `round` to 1, and MUST treat tasks without a `stage` as `f4`. For such a legacy loop, if `goal` is non-empty the system MUST prefill `goal.md` from it and MUST treat `trigger.json` as already triggered, so that existing loops keep kicking.

Stage artifacts MUST be stored under the loop workspace at `loopspec/loops/<id>/` (the task cwd if set, otherwise the daemon working directory). `$LOOP_HOME/index.json` MUST keep `currentLoopId`, `loopIds`, and `loopRoots`. Spec session MUST persist the SDD four-file set `goal.md`, `spec.md`, `design.md`, `tasks.md`. Apply MUST persist `trigger.json`. Run stages MUST persist `verify.md`, `decisions.md`, `exit.md`. The system MUST NOT write those artifacts at the workspace root (`goal.md` next to `src/`). `state.tasks` MUST be the parse of `tasks.md` plus runtime fields (`status`, `workerId`, `control`); it MUST NOT be a second source of graph truth. If a legacy loop has `discover.md` and no `design.md`, the system MUST rename it. If it has in-memory `tasks[]` and no `tasks.md`, the system MUST render `tasks.md`. Criteria that still live only in an old `goal.md` MUST be split into `spec.md`. If `$LOOP_HOME/loops/<id>/` or `$LOOP_HOME/loopspec/loops/<id>/` still exists, the system MUST move it to the workspace `loopspec/loops/<id>/` on read.

Every newly created loop MUST receive an explicit immutable `name` used as its ID and directory name. The name MUST match `[a-z][a-z0-9]*(?:-[a-z0-9]+)*`, MUST NOT consist only of hexadecimal characters, and MUST be globally unique in the loop index. Creation MUST also receive an existing workspace directory and MUST persist artifacts directly under `<workspace>/loopspec/loops/<name>/`. Tasks generated for that loop MUST inherit the selected workspace as `cwd`. Existing legacy random-ID loops MUST remain readable.

#### Scenario: New loop starts in spec session
- **WHEN** 用户新建 loop
- **THEN** 该 loop MUST 有 f1..f7 七段、`round=1`，`trigger.json` MUST 无 `at`，MUST NOT 立刻 kick 任何任务

#### Scenario: Legacy loop is backfilled
- **WHEN** daemon 读到本 change 之前创建、且 `goal` 非空的 loop
- **THEN** 系统 MUST 补齐七段与 `round=1`，无 `stage` 的任务 MUST 视为 `f4`，`trigger.json` MUST 视为已触发

### Requirement: Main agent directly maintains loop Markdown
The main agent MUST run from the loop workspace with file-write access and MUST directly maintain the current loop's `goal.md`, `spec.md`, `design.md`, `tasks.md`, `verify.md`, `decisions.md`, and `exit.md` under `loopspec/loops/<loop-id>/`. Its final response MUST be normal user-facing text and MUST NOT require a supervisor JSON envelope.

The daemon MUST exclusively own `state.json`, `trigger.json`, PID values, native or formatted session IDs, worker IDs, and task runtime status. The main agent MUST NOT write or invent those values and MUST NOT Apply, kick, or bind a task to the main session.

Every task in `tasks.md` MUST use the exact shape `## <id> <title>` followed by `- stage:`, `- assignee:`, `- dependsOn:`, and `- prompt:` with an indented prompt body. New pending tasks MUST be launched by the daemon. Changing the prompt of a `stuck` or `failed` task MUST request continuation on its existing session rather than create a separate continuation payload.

The main agent MAY write loop Markdown for technical design, verification, and decisions. It MUST NOT write business code itself (source, tests, dependencies, APIs, or data structures). When the user asks for an implementation, the main agent MUST treat that as in-scope work for this loop: it MUST update `tasks.md` (and `goal.md` / `spec.md` / `design.md` if needed) so a subagent can do it. It MUST NOT refuse by saying the request is outside the current loop or outside the main agent's job, and MUST NOT only offer to add a task.

#### Scenario: Main agent updates artifacts without an envelope
- **WHEN** a main-agent turn clarifies the goal and task graph
- **THEN** the agent MUST write the corresponding Markdown files directly and MUST reply with ordinary user-facing text, without returning required goal/tasks JSON

#### Scenario: User-requested implementation is delegated
- **WHEN** the user asks the main agent to implement business code, even if it was not in the original goal
- **THEN** the main agent MUST add or update a task in `tasks.md` for a subagent, MUST NOT write that business code itself, and MUST NOT refuse as out of scope

### Requirement: Agent calls have correlated bounded I/O logs
Every main-agent and task-agent call MUST emit one-line JSON `agent.input` and `agent.output` service logs correlated by a generated `requestId`. Records MUST include `loopId`, `taskId` (`main` for the main agent), agent `kind`, mode, cwd, native `sessionId`, formatted `workerId`, and payload character count. Output MUST also include pid, exit code, status, and duration. A fresh session MAY have null session fields on input but MUST populate them on output once discovered. Input and output bodies MUST be capped at 8192 characters with the original length and a `truncated` flag. Environment variables and full command lines MUST NOT be logged.

### Requirement: Stage advance requires its artifact
`POST /api/stage/advance` MUST mark a stage `done` **only if** that stage's completion gate passes, and MUST otherwise fail with a Chinese message naming what is missing. The gates are:

- `f1`: `goal.md` has a non-empty goal and `spec.md` has at least one success criterion. File-line citations in `spec.md` or spec chat are optional; if present they MUST resolve inside the workspace.
- `f2`: `trigger.json` has `at` (Loop Apply). Writing `at` MUST also require the `f1` and `f3` gates to pass. `plan` MUST NOT write `at`.
- `f3`: `tasks.md` parses to an acyclic graph; every `f4`/`f5` task has an assignee and a non-empty prompt; there is at least one `f4` task, or `design.md` explicitly states no Act work is needed. Unparseable `tasks.md` MUST fail this gate.
- `f4`: every task on that stage is `done`.
- `f5`: every success criterion from `spec.md` has a verdict in `verify.md` and all of them pass; every task on that stage is `done`.
- `f6`: `decisions.md` is non-empty.
- `f7`: `exit.md` is non-empty.

In addition, for every stage, any task on that stage MUST be `done` before the stage can advance. A stage marked `stale` MUST NOT count as `done`. The current stage MUST be the first stage that is not `done` or is `stale`.

`POST /api/stage/artifact` MUST persist the text of one stage artifact without advancing.

#### Scenario: Advance blocked by unfinished tasks
- **WHEN** `f4` 上仍有任务为 `running` 或 `failed`，用户点推进
- **THEN** 请求 MUST 失败，`f4` MUST 仍为 `pending`

#### Scenario: Verify fails a criterion
- **WHEN** `verify.md` 中任一 F1 标准为 fail
- **THEN** `f5` MUST NOT 推进，loop MUST NOT 被标为 `done`

#### Scenario: Loop cannot finish without exit
- **WHEN** `f5` 全 pass 但 `exit.md` 为空
- **THEN** `loop.status` MUST NOT 为 `done`

### Requirement: Spec status is harness-computed; Loop Apply starts the loop
`GET /api/spec/status` MUST return `{ applyReady, gaps: [{ code, message }] }` for the current loop, using the same `f1` and `f3` gates as advance/Apply. `GET /api/state` MUST embed the same fields on each unapplied loop. `loopaide status` MUST print the Chinese gap list while the loop has no `trigger.json.at`. The main agent's `notes` MUST NOT be the source of truth for `applyReady`.

`POST /api/apply` and `loopaide apply` MUST write `trigger.json` `{ kind: "manual", at, by }` and then `kickReady` **only if** `applyReady`. `kickReady` MUST spawn **every currently ready** task in that pass (distinct print-mode session / `workerId` per task) until `loop.maxRunning` (default 4) or daemon `LOOP_MAX_RUNNING` (default 8). It MUST NOT kick ready tasks one-at-a-time waiting for a human. Remaining ready tasks MUST stay `pending` until a slot frees. Otherwise apply MUST fail (HTTP 4xx / non-zero) with those `gaps`, MUST NOT write `at`, and MUST NOT kick. `plan`, `plan --new`, Web create, spec chat, and `tick` MUST NOT write `at`.

#### Scenario: Plan does not apply
- **WHEN** 用户 `loopaide plan "补登录"` 或 Web 新建 loop
- **THEN** `trigger.json` MUST 无 `at`，MUST NOT kick，`applyReady` 可以仍为 false

#### Scenario: Apply fans out parallel Act agents
- **WHEN** spec 已 apply-ready，`tasks.md` 有三个互不依赖的 `f4` 任务且 `maxRunning>=3`，用户 Loop Apply
- **THEN** `trigger.json` MUST 有 `at`，三个任务 MUST 几乎同时 `running`，MUST 有三个不同的 `workerId`

#### Scenario: Apply kicks ready Act tasks
- **WHEN** spec 已 apply-ready 且用户 Loop Apply，且已有 `f4` 任务满足 DAG ready
- **THEN** `trigger.json` MUST 有 `at`，那些 `f4` 任务 MUST 被 kick

#### Scenario: Loop Apply refused without criteria
- **WHEN** spec 尚无成功标准且用户 Loop Apply（`POST /api/apply` 或 `loopaide apply`）
- **THEN** 请求 MUST 失败并中文列出缺口，`trigger.json` MUST 仍无 `at`，MUST NOT kick

### Requirement: Ready requires the stage gate as well as the DAG
A task MUST carry a `stage` of `f1`..`f7`. In addition to the existing ready rule (pending, non-empty prompt, discovered assignee, `control=harness`, worker is not `mainWorkerId`, `dependsOn` all `done`, under `maxRunning`), a task MUST NOT be kicked unless every stage before its own `stage` is `done`. Because `f2` gates on the trigger, no task on `f3` or later MUST be kicked before the operator has started the loop. `dependsOn` MUST be allowed to cross stages, and tasks on the same stage without dependencies MUST be able to run in parallel.

#### Scenario: Verify task waits for Act
- **WHEN** `t5.stage=f5` 且 `f4` 上仍有任务未 `done`
- **THEN** harness MUST NOT kick `t5`，即使 `t5.dependsOn` 已满足

#### Scenario: No kick before trigger
- **WHEN** loop 已有可执行任务但 `trigger.json` 没有 `at`
- **THEN** harness MUST NOT kick 任何任务

#### Scenario: Same stage runs in parallel
- **WHEN** `f4` 上两个任务都 ready 且未超 `maxRunning`
- **THEN** harness MUST 同时 kick 两个

#### Scenario: Stage advance releases the next stage
- **WHEN** `f4` 推进为 `done` 且 `f5` 上的任务 `dependsOn` 已满足
- **THEN** harness MUST 立刻 kick 该 `f5` 任务

### Requirement: A loop can run multiple rounds
`exit.md` MAY carry a `next` of `f1` or `f3`. On advancing `f7` with `next`, the system MUST increment `round`, MUST clear `done` on the stages from `next` onward, and MUST continue the same loop rather than creating a new one. On advancing `f7` without `next`, `loop.status` MUST become `done` and the harness MUST NOT kick further tasks.

Changing the goal or the success criteria (editing `goal.md` or `spec.md`, or a main-agent turn that rewrites them) MUST reopen `f1` and MUST mark `f3` through `f7` as `stale`. It MUST NOT clear `f2`. It MUST NOT kill any running process, and MUST NOT clear `workerId` on existing tasks. After that change, tasks MUST NOT be kicked until `f3` is apply-ready again and the operator Loop Applies (or, if this round already has `at`, until `f3` is advanced again).

#### Scenario: Exit asks for another round
- **WHEN** `exit.md` 写 `next: f3` 且用户推进 `f7`
- **THEN** `round` MUST 加 1，当前段 MUST 回到 `f3`，loop MUST NOT 变成 `done`

#### Scenario: Goal change stales downstream
- **WHEN** loop 在 `f4`、有任务 `running`，用户改写 `goal.md` 或 `spec.md`
- **THEN** `f3`–`f7` MUST 为 `stale`，当前段 MUST 回到 `f1`，正在跑的进程 MUST 仍在

#### Scenario: No kick while stale
- **WHEN** `f3` 处于 `stale` 且尚未重新推进
- **THEN** harness MUST NOT kick 任何 `f4` 及以后的任务

## MODIFIED Requirements

### Requirement: User-marked terminal states are sticky
`done` and `fail` MUST set task `status` to `done` or `failed` and MUST set `lastEvent` to `user`. Observation MUST NOT overwrite these terminal states. After a successful `done`, the harness MUST immediately kick every **ready** pending task on that loop (same ready rule as watch, including the stage gate), without waiting for the next watch tick and without calling the main agent.

#### Scenario: Mark done
- **WHEN** 用户执行 `loopaide done t1`
- **THEN** 任务 status MUST 为 `done`，后续观察不得改回 `running`

#### Scenario: Mark done kicks dependents
- **WHEN** `t2.dependsOn` 含 `t1`、`t2` 与 `t1` 同段、`t2` 已有 prompt 且 `control=harness`，用户 `done t1`
- **THEN** harness MUST 立刻 spawn `t2`，MUST NOT 为此调用主 agent，MUST NOT 等到下一轮 watch

### Requirement: Operator talk stays on harness print-mode
Each task MUST have `control` of `harness` (default) or `human`. Chat UI send, queue, and stop MUST leave `control=harness` and MUST NOT open a PTY. `POST /api/attach` MUST fail as specified in cli-worker-launch. Binding a task to `loop.mainWorkerId` MUST still be rejected. Continue, done and fail MUST work for a task on any stage, not only `f4`. While a print-mode pid is live, a new Chat UI send MUST queue rather than kick a second process on that session.

If `control=human` is still set (legacy), harness MUST NOT kick that task, but MUST still apply stream terminal success/failure to `status`.

#### Scenario: Chat UI does not mark human
- **WHEN** 用户对已 bind 任务在 Chat UI 发送
- **THEN** 该任务 `control` MUST 仍为 `harness`，MUST NOT 启动 PTY

#### Scenario: Queue instead of second process
- **WHEN** 任务 print-mode pid 仍活且用户再发送
- **THEN** harness MUST 入队，MUST NOT 再 spawn 抢同一 `workerId`

#### Scenario: Chat works on a verify task
- **WHEN** 用户对 `f5` 上已 bind 的任务在 Chat UI 说话
- **THEN** 系统 MUST 允许，规则与 `f4` 相同
