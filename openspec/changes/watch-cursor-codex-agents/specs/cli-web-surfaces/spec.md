## ADDED Requirements

### Requirement: CLI binary loopaide
The distribution MUST expose a `loopaide` launcher. It MUST reuse an already-running daemon at `http://127.0.0.1:8787` (start the Spring Boot daemon if needed; persist pid in `$LOOP_HOME/loopaide.pid`). With a TTY and no subcommand it MUST open the TUI on the **loop list**, not a PTY. Typing on that list MUST NOT send `plan` until the user has selected a loop. Subcommands `plan`, `tick`, `continue`, `agents`, `main`, `add`, `assign`, `bind`, `done`, `fail`, `kick`, `status`, `ls`, `diff`, `open`, `watch`, `use`, `archive`, `attach`, and `stop` MUST call the same HTTP API as the web console and MUST NOT spawn a second worker runtime. A first positional argument that equals a known loop id MUST `use` that loop and attach its main session. A quoted or non-subcommand goal (`loopaide "补测试"`) MUST be `plan` with that text. Unknown subcommands MUST print usage in Chinese and exit non-zero. `--help` MUST print Chinese usage and exit 0. `plan` MUST accept `--main cursor|codex` and `--new`.

#### Scenario: Second loopaide reuses the daemon
- **WHEN** daemon 已在跑且用户再执行 `loopaide`
- **THEN** 系统 MUST 连上现有 `127.0.0.1:8787`，MUST NOT 再起第二个 daemon
- **AND** TUI MUST 先展示 loop 列表，MUST NOT 立刻 attach 某个 PTY

#### Scenario: Status after first plan
- **WHEN** 用户 `loopaide plan "补测试"` 后执行 `loopaide status`
- **THEN** 输出 MUST 包含 goal `补测试`、主 agent、subagent 任务表以及由 JSON stream 得到的 worker 摘要

#### Scenario: Unknown command
- **WHEN** 用户执行 `loopaide foo` 且 `foo` 既不是子命令也不是已有 loop id
- **THEN** 进程 MUST 非 0 退出并打印中文用法

#### Scenario: Bare goal still plans
- **WHEN** 用户执行 `loopaide "补测试"`
- **THEN** 系统 MUST 等价于 `loopaide plan "补测试"`

### Requirement: CLI lists existing loops before attaching
`loopaide ls` MUST print every non-archived loop (id, goal, status, mainAgent, whether the daemon PTY is live) and mark `currentLoopId`. With a TTY and no subcommand, the TUI home MUST show the same list. Selecting a row MUST `use` that loop and attach its existing main session (reuse PTY / `--resume` / create only if no id). Detach from a loop PTY MUST return to this list and MUST NOT kill the session. An empty store MUST show an empty list and tell the user to `loopaide plan "<goal>"`, and MUST NOT create a loop.

#### Scenario: List two loops
- **WHEN** Store 里有 loop `a`（current、goal `补测试`）和 loop `b`（goal `改文档`）且用户执行 `loopaide ls`
- **THEN** 输出 MUST 包含这两行，并标明 `a` 为当前

#### Scenario: Open loopaide sees the list
- **WHEN** 同上且用户执行无参数的 `loopaide`
- **THEN** TUI MUST 列出 `a` 与 `b`，MUST NOT 自动 attach `a` 的 PTY

#### Scenario: Pick a loop reuses its session
- **WHEN** 用户在列表选中 `b` 且 `b.mainWorkerId` 已有值
- **THEN** 系统 MUST 把 current 设为 `b` 并 attach 该 session，不得新建 chatId

#### Scenario: Detach returns to the list
- **WHEN** 用户从 loop `b` 的主 PTY detach
- **THEN** TUI MUST 回到 loop 列表，`b` 的主 session MUST 仍在 daemon 中

#### Scenario: Empty home
- **WHEN** 尚无 loop 且用户执行 `loopaide`
- **THEN** TUI MUST 显示空列表并提示 `loopaide plan "<goal>"`，不得自动建 loop

### Requirement: Status shows managed stream workers
`status` MUST merge the active loop with observation derived from launched CLI JSON streams. It MUST NOT discover workers by scanning Cursor or Codex session files.

#### Scenario: Status with no unmanaged chats
- **WHEN** 活动 loop 存在且本机另有未托管的 `store.db` / Codex jsonl
- **THEN** `loopaide status` MUST 只展示 loop 里的主 session 与已 bind 任务 worker

### Requirement: Watch prints only on change
`watch` MUST poll stream-updated loop state and print a Chinese summary only when the snapshot hash changes, until interrupted. `watch` MUST tick every loop whose `status` is `running` unless that loop `mainControl=human`.

#### Scenario: First watch tick
- **WHEN** 用户启动 `loopaide watch`
- **THEN** 立即打印一次当前状态
- **AND** 状态未变时 MUST 不再刷屏

### Requirement: Local web operator console on serve
`serve` MUST be satisfied by the daemon listening on `127.0.0.1:8787` (PORT override). Starting the daemon MUST start this HTTP server. A separate `loopaide serve` MAY only ensure the daemon is up. The console MUST be Chinese and MUST follow the operator-console prototype layout with **only two working pages** in v1: **Loops** (card grid of all non-archived loops) and **Overview** (the current loop: main-agent chat, task table, one subagent xterm, and a **changes** panel). A left sidebar MUST list Loops, Overview, and the current loop's agents (main session plus bound tasks). `GET /api/state` MUST return JSON with `currentLoopId`, `loops` (each including `mainAgent`, `mainControl`, tasks with `control`), and `workers` (a map keyed by kind, v1 keys `cursor` and `codex`). `GET /api/agents` MUST return the discovery snapshot from the registry. Progress MUST refresh at least every 2 seconds without a full manual reload.

v1 MUST NOT implement: F1–F7 stage strip, repo-local `.loopaide/spec/` workspace, a cross-loop Queue page, Runs, Logs, Spec, Settings, Pause loop, an in-browser Monaco/LSP editor, or Cursor IDE Agent as a worker. Opening the `cursor` IDE binary on a task cwd for files/diff is required when `cursor` is on PATH.

#### Scenario: Open console
- **WHEN** daemon 已在听且浏览器请求 `/`
- **THEN** 页面 MUST 先展示 Loops 卡片列表（goal、status、任务计数）；空列表时提示用 New loop / `plan`

#### Scenario: Open a loop
- **WHEN** 用户点击一张 loop 卡片
- **THEN** 系统 MUST `use` 该 loop 并进入 Overview：主对话、任务表、接手终端、git 改动列表、「在 Cursor 打开」

#### Scenario: New loop from web
- **WHEN** 用户在 Loops 点 New loop 并提交 goal
- **THEN** 系统 MUST 走 `plan --new`，列表中 MUST 出现新卡片且旧 loop 仍在

#### Scenario: State API
- **WHEN** 客户端请求 `GET /api/state`
- **THEN** 响应 MUST 为 JSON，包含 `currentLoopId`、`loops` 与按 kind 分组的 `workers`，不得要求认证

### Requirement: Main agent chat is live on the web
The console MUST provide a chat composer for the main agent. Submitting a message MUST call the same chat path as `POST /api/chat`. Assistant tokens/text MUST stream to the page (SSE or WebSocket) without waiting for the user to reload. Chat MUST refuse while the main-agent terminal PTY is attached.

#### Scenario: Stream a reply
- **WHEN** 用户在对话框发送一条消息且主 agent 开始输出
- **THEN** 页面 MUST 在本轮结束前逐步显示 assistant 文本

### Requirement: Main agent page has its own terminal
Overview MUST default to main-agent **chat**, not the main PTY. A takeover control MUST attach an xterm via `ws://127.0.0.1:<port>/ws/pty?target=main` to the daemon PTY for `mainWorkerId` if it already exists. If only the id exists, resume that id into a daemon PTY and reuse it thereafter. Chat, `plan`, and `tick` MUST refuse while a client is attached to that main PTY. Detach MUST return to chat and MUST NOT kill the PTY.

#### Scenario: Open main terminal
- **WHEN** 用户在主 agent 页打开终端
- **THEN** 该 xterm MUST 显示主 agent 的交互式 CLI，`loop.mainControl` MUST 为 `human`

#### Scenario: Main chat blocked during terminal
- **WHEN** 主 agent 终端已接管且用户发送对话
- **THEN** 系统 MUST 拒绝，提示先结束终端接管

### Requirement: Subagent takeover uses the subagent terminal
The console MUST expose a 接手 action per subagent task. 接手 MUST attach the operator to **that task's current coding agent** (`workerId`) via `ws://127.0.0.1:<port>/ws/pty?taskId=`. If a daemon PTY already exists, attach MUST reuse it. If only the id exists, resume that id into a PTY. If `workerId` is empty, create one session then attach it. 接手 MUST NOT spawn a second unbound session, MUST NOT send input to the main agent, and MUST set `control=human`. The operator MUST be able to type prompts in that interactive CLI so the coding agent edits the task cwd. Switching the focused sub view MUST NOT kill the previous pane. Websocket close MUST disconnect the viewer only.

#### Scenario: Take over a subagent
- **WHEN** 任务 `t1` 已 bind `codex:abc` 且用户点接手
- **THEN** 子 agent 终端 MUST resume `codex:abc` 的交互式 CLI，不得新开 thread，任务 `control` MUST 为 `human`

#### Scenario: Human prompts the coding agent
- **WHEN** 接手后用户在该终端输入一句改代码的 prompt
- **THEN** 该输入 MUST 进入当前 coding agent，随后工作区改动 MUST 能在 git 改动面板看到

#### Scenario: Main and sub terminals together
- **WHEN** 主 agent 终端已接管且用户再接手 `t1`
- **THEN** 两个 PTY MUST 都可用，不得因为主 agent 占用而拒绝子任务接手

#### Scenario: One sub terminal
- **WHEN** `t1` 正在接手且用户再接手 `t2`
- **THEN** 视图 MUST 接到 `t2`，`t1` 在 daemon 里的进程 MUST 仍在

### Requirement: Operator changes code via the subagent first
To change implementation, **接手** attaches the operator to the bound coding agent CLI in the loopaide terminal so they can prompt it. **在 Cursor 打开** MUST launch the Cursor IDE on that task cwd (or a file) so the operator can view git diff and edit with LSP. **Continue** is a one-shot prompt when not attached. Continue MUST refuse if `control=human`.

#### Scenario: Send a fix to the Codex worker
- **WHEN** 改动列表选中 `src/A.java`，用户写「把空指针判掉」并点交给 subagent
- **THEN** 系统 MUST `continue` 该任务，prompt 含该路径与这句话，MUST NOT 发给主 agent

#### Scenario: Attach to prompt in the agent CLI
- **WHEN** 用户对已 bind 的 Codex 任务点接手
- **THEN** xterm MUST 接到该 session 的交互式 CLI，随后改动仍落在任务 cwd

### Requirement: Changes panel lists git diff; files open in Cursor
The console MUST show a git changes list for the selected task alongside the 接手 terminal. `loopaide diff [task-id]` and `GET /api/changes?taskId=` MUST run git in that task's `cwd`. Clicking a path or **在 Cursor 打开** MUST call `POST /api/open` / `loopaide open [task-id] [path]`, which execs the `cursor` IDE binary on that cwd or `cursor -g path:line`. It MUST NOT start Cursor IDE Agent, MUST NOT call the SDK, and MUST NOT change `workerId`. If `cursor` is missing, MUST return a Chinese error; the git list MUST still work. Paths MUST stay under the task cwd. MUST NOT read `~/.codex/sessions` or `store.db`. MUST NOT embed Monaco.

#### Scenario: Review Codex edits in Cursor
- **WHEN** Codex 任务 cwd 有相对 HEAD 的改动且用户点「在 Cursor 打开」
- **THEN** 系统 MUST 启动 `cursor <cwd>`，MUST NOT 新开一条 CLI session
- **AND** 该任务 `workerId` MUST 仍是原来的 `codex:<thread_id>`

#### Scenario: Open one file
- **WHEN** 用户点击改动列表中的 `src/A.java` 且 PATH 上有 `cursor`
- **THEN** 系统 MUST 用 `cursor -g` 打开该文件（路径在 cwd 内）

#### Scenario: Cursor IDE missing
- **WHEN** PATH 上没有 `cursor` 且用户请求打开
- **THEN** 请求 MUST 失败并提示安装 Cursor；`loopaide diff` MUST 仍能打印 diff

#### Scenario: Codex task has uncommitted edits
- **WHEN** 任务 `t1` assignee 为 `codex`、`cwd` 为某 git 仓库、工作区相对 HEAD 有改动，用户执行 `loopaide diff t1`
- **THEN** 输出 MUST 列出那些路径及 unified diff，MUST NOT 打开 `~/.codex/sessions`

#### Scenario: Not a git repo
- **WHEN** 任务 cwd 不是 git 仓库且用户请求 changes
- **THEN** git 列表 MUST 为空并中文说明；在 Cursor 打开该目录 MUST 仍可执行（若 `cursor` 存在）

### Requirement: Web writes use the same commands as CLI
The server MUST accept POST JSON endpoints that perform the same store mutations as CLI: `/api/plan`, `/api/tick`, `/api/continue`, `/api/main`, `/api/add`, `/api/assign`, `/api/bind`, `/api/done`, `/api/fail`, `/api/kick`, `/api/chat`, `/api/attach`, `/api/detach`, `/api/use`, `/api/archive`, `/api/open`. Validation failures MUST return HTTP 4xx with a Chinese `error` string. `/api/plan` and `/api/chat` MUST create a loop when none exists. `POST /api/plan` with `{ "new": true }` MUST create an additional loop.

#### Scenario: Add task from web
- **WHEN** 操作台 POST `/api/add` 且 body 含 `{ "title": "补登录测试" }` 且活动 loop 存在
- **THEN** 随后 `GET /api/state` MUST 包含该任务

### Requirement: Bind to localhost only
The HTTP server MUST bind `127.0.0.1` and MUST NOT listen on `0.0.0.0`.

#### Scenario: Not world reachable
- **WHEN** `serve` 启动成功
- **THEN** 监听地址 MUST 是 127.0.0.1，不得暴露到局域网
