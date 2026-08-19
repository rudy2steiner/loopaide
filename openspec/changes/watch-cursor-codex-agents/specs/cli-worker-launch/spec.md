## ADDED Requirements

### Requirement: Kick and attach dispatch through SubAgent
`kick`, `continue`, and `attach` MUST resolve `assignee` (or `loop.defaultSubAgent` if empty) via `SubAgentRegistry` and MUST call that adapter's `spawn` / `resume` / `attachPty`. They MUST refuse if `workerId` equals `loop.mainWorkerId`. Kick MUST return after bind while a harness reader consumes stdout through `parseLine`. Raw NDJSON MUST append via `Store.appendLog`. The task MUST store `pid` and move to `running` only after the adapter process starts.

#### Scenario: Empty assignee uses default subagent
- **WHEN** loop `mainAgent=cursor` 且任务 `assignee` 为空，用户 `loopaide kick t1`
- **THEN** 系统 MUST 按 `defaultSubAgent` 从 registry 取出 adapter 并 kick 一条 **新** session

#### Scenario: Kick refuses main session
- **WHEN** 任务 `workerId` 等于 `loop.mainWorkerId` 且用户 `kick`
- **THEN** 系统 MUST 拒绝并提示任务不能占用主 agent

### Requirement: Plan launches or resumes the main agent session
`plan` and `tick` MUST launch the main agent using the `SubAgent` for `loop.mainAgent` (same spawn/resume/parseLine as subagents of that kind) but MUST store the session id only in `loop.mainWorkerId`, never in `tasks[].workerId`. Session ids MUST come from `parseLine`. The first `plan` MUST create the main session; later `plan`/`tick` MUST resume that id. `plan`/`tick` MUST wait for the adapter's terminal success event before parsing supervisor JSON.

#### Scenario: First plan stores mainWorkerId
- **WHEN** `mainWorkerId` 为空且用户 `loopaide plan "补测试"`（无 loop 时创建 loop，有 loop 时直接拉起）
- **THEN** 系统 MUST 创建主 session，把 id 写入 `loop.mainWorkerId`，且 tasks 中不得出现该 id

### Requirement: Kick launches Cursor Agent CLI for Cursor tasks
When the resolved kind is `cursor` and the task is not terminal, `CursorSubAgent` MUST use the `agent` executable if present, else `cursor-agent`. If `workerId` is empty, it MUST spawn print-mode with `--output-format stream-json` (MUST NOT call `create-chat`), bind `cursor:<session_id>` from the stream `system.init` event. If `workerId` is already `cursor:<chatId>` and it is not the main session, it MUST `--resume=<chatId>` and MUST NOT start an unbound new session. The spawned command MUST include `-p`, `--trust`, `--workspace <cwd>`, `--output-format stream-json`, and the task prompt (`prompt` if non-empty else `title`).

#### Scenario: First kick binds session id from stream
- **WHEN** 任务 `assignee=cursor` 且 `workerId` 为空，用户 `loopaide kick t1`
- **THEN** 系统 MUST 以 `-p --trust --output-format stream-json` 启动，从 `system.init.session_id` bind `cursor:<session_id>`，任务为 `running`，MUST NOT 调用 `create-chat`

#### Scenario: Second kick resumes same chatId
- **WHEN** 任务已 bind `cursor:8d8a12cb-aa45-4bf4-b93f-36ee8c58c225` 且用户再次 `kick`
- **THEN** 系统 MUST 使用 `--resume=8d8a12cb-aa45-4bf4-b93f-36ee8c58c225 --output-format stream-json`，MUST NOT 另开未 bind 的新 session

#### Scenario: Missing system.init
- **WHEN** Cursor 进程退出且始终没有 `system.init`
- **THEN** 任务 MUST 变为 `failed`，并记录中文原因

### Requirement: Kick launches Codex exec for Codex tasks
When `assignee` is `codex` and the task is not terminal, `CodexSubAgent` MUST spawn `codex exec --json`. If `workerId` is empty it MUST use `codex exec --json -C <cwd> --skip-git-repo-check -- "<prompt>"` and bind `codex:<thread_id>` from `thread.started`. If `workerId` is `codex:<session_id>` it MUST resume that session with `--json` rather than start a new one.

#### Scenario: Kick a Codex task
- **WHEN** 任务 `assignee=codex`、`cwd` 为某仓库、`title` 为 `补登录测试`，用户执行 `loopaide kick t1`
- **THEN** 系统 MUST 启动 `codex exec`，记录 pid，任务 status 为 `running`

### Requirement: Missing CLIs are hard failures
If the required executable is not on `PATH` (`agent`/`cursor-agent` for Cursor tasks, `codex` for Codex tasks), `kick` MUST fail with a Chinese error and MUST NOT mark the task `running`.

#### Scenario: Cursor CLI missing
- **WHEN** PATH 上没有 `agent` 也没有 `cursor-agent`，用户 kick Cursor 任务
- **THEN** 命令 MUST 非 0 退出，任务保持原 status

#### Scenario: Codex not installed
- **WHEN** 本机找不到 `codex` 且用户 `kick` 某 Codex 任务
- **THEN** 命令 MUST 非 0 退出，任务保持原 status

### Requirement: Cursor resume failure is a failed task
If `agent --resume=<chatId> -p` exits non-zero because the id is not a CLI chat (including an IDE transcript uuid), kick MUST set the task to `failed` and return a Chinese error stating the id is not a cursor-agent chatId.

#### Scenario: IDE id cannot resume
- **WHEN** 任务 bind 了一个不能被 `agent --resume` 识别的 id 且用户 kick
- **THEN** 任务 MUST 变为 `failed`，错误信息 MUST 说明这不是 cursor-agent chatId

### Requirement: Codex bind comes from the JSON stream
After a successful Codex kick with empty `workerId`, the harness MUST bind the task exactly once to `codex:<thread_id>` from the first `thread.started` event. It MUST NOT discover or match sessions by scanning `~/.codex/sessions`.

#### Scenario: Bind after Codex kick
- **WHEN** kick 成功且 stream 出现 `thread.started` 带 `thread_id`
- **THEN** 该任务 `workerId` MUST 被设为该 `codex:<thread_id>`

#### Scenario: Missing thread.started
- **WHEN** Codex 进程退出且始终没有 `thread.started`
- **THEN** 任务 MUST 变为 `failed`，并记录中文原因

### Requirement: No default approval bypass
Cursor kick MUST NOT add `--force` or `--yolo` unless the user explicitly opts in via a documented flag. Codex kick MUST NOT add `--dangerously-bypass-approvals-and-sandbox` unless the user explicitly opts in. Cursor kick MUST still pass `--trust` and `-p` by default.

#### Scenario: Default Cursor flags
- **WHEN** 用户执行无额外 flag 的 `loopaide kick` 且任务为 Cursor
- **THEN** 命令 MUST 含 `-p` 与 `--trust`，MUST NOT 含 `--force` 或 `--yolo`

#### Scenario: Default Codex flags
- **WHEN** 用户执行无额外 flag 的 `loopaide kick` 且任务为 Codex
- **THEN** 生成的 `codex exec` 命令 MUST 不含 `--dangerously-bypass-approvals-and-sandbox`

### Requirement: Kick does not start the Cursor IDE
`kick` MUST NOT invoke the `cursor` IDE binary, MUST NOT open a GUI window, and MUST NOT call Cursor SDK `Agent.create` / `Agent.resume`.

#### Scenario: Headless only
- **WHEN** 用户 kick 一个 Cursor 任务
- **THEN** 启动的可执行文件 MUST 是 `agent` 或 `cursor-agent`，不得是 `cursor`

### Requirement: Attach launches an interactive PTY
Attach MUST stop any harness print-mode reader for the target session and spawn an interactive CLI using that kind's `SubAgent.attachPty` (Cursor: `--resume` with `--trust` and `--workspace`, MUST NOT pass `-p`; Codex: interactive `resume`, MUST NOT pass `--json`).

For a task: set `control=human`. If `workerId` is empty, first create a session using the same kick stream until a session id exists, then stop print-mode before opening the PTY. Attach MUST still refuse to bind that PTY as a **task** worker equal to `loop.mainWorkerId` (tasks cannot occupy the main session). Use `target=main` to attach the main session instead.

For `target=main`: set `loop.mainControl=human`. If `mainWorkerId` is empty, first create the main session then stop print-mode.

#### Scenario: Attach stops print mode then opens PTY
- **WHEN** 任务正在 print-mode running 且用户接手
- **THEN** 系统 MUST 先停掉该 stream reader，再在 PTY 里 `--resume` 同一 session

#### Scenario: Attach does not start a new coding agent
- **WHEN** 任务已 bind `cursor:8d8a12cb-aa45-4bf4-b93f-36ee8c58c225` 且用户接手
- **THEN** PTY MUST `--resume=8d8a12cb-aa45-4bf4-b93f-36ee8c58c225`，MUST NOT 创建新的 chatId

#### Scenario: Attach main opens main PTY
- **WHEN** `mainWorkerId` 已存在且用户 attach `target=main`
- **THEN** 系统 MUST 在主 agent 页终端 resume 该 session，`loop.mainControl` MUST 为 `human`

#### Scenario: Task cannot attach as the main session
- **WHEN** 用户把某任务 attach 且该任务 `workerId` 等于 `loop.mainWorkerId`
- **THEN** 命令 MUST 失败，并说明任务不能占用主 agent；主 agent 请用 `target=main`
