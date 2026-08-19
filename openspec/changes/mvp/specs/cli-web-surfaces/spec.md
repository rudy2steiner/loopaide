## MODIFIED Requirements

### Requirement: Local web operator console on serve
`serve` MUST be satisfied by the daemon listening on `127.0.0.1:8787` (PORT override). The console MUST be Chinese and MUST have **exactly three working surfaces**:

- **总览** (default first paint): a cross-loop dashboard. It MUST show loop counts by status, the loops that need a human (`stuck`, `failed`, or a non-empty Chat UI queue), and one row per loop with goal, current stage as `Fn · round N`, and main agent. It MUST NOT show long logs, a full git list, chat, or a task table.
- **循环**: the management surface. A card grid of all non-archived loops with search and New loop. Each card MUST show goal, current stage, `round`, and task counts.
- **Loop 详情**: the per-loop workspace, reached by clicking a card. It MUST `use` that loop.

A left sidebar MUST list 总览, 循环, the main session, and the tasks **of the currently selected stage**. `GET /api/state` MUST return JSON with `currentLoopId`, `loops` (each including `mainAgent`, `mainControl`, `stages`, `currentStage`, `round`, and tasks with `control` and `stage`), and `workers`. Progress MUST refresh at least every 2 seconds without a full manual reload.

v1 MUST NOT implement: Queue (cross-loop), Runs, Logs, Spec, Settings, Pause loop, Monaco/LSP **editing of business files**, ETA/Health, interactive PTY takeover, voice, Cursor IDE Agent as a worker, or the Cursor SDK. A **read-only** Monaco (or equivalent) line-numbered view for citing into Chat is in scope.

### Requirement: Chat UI is the only operator conversation surface
The console MUST NOT expose 接手终端, xterm, or a PTY for talking to the main agent or a task. `POST /api/attach` MUST return 410 with a Chinese message that Chat UI replaces takeover. The loop workspace MUST provide a Composer-style Chat UI for the main agent by default and for a selected task of the current stage.

The Chat UI MUST support: typewriter streaming of assistant text; **tool cards** from the same stream (`tool_call` started/completed, correlated by `call_id`); sending a message while a run is in progress MUST enqueue it and MUST NOT kill the print-mode process; a 停 action MUST signal the current print-mode process to exit, MUST keep `workerId` / `mainWorkerId`, and MUST then start the next queued prompt if any. The input bar MUST use a Cursor-style single rounded composer with a text area over one compact toolbar. It MUST offer Agent / Plan / Ask as one selector (mapped to CLI `--mode`, omit for Agent), a model picker (`--model`), typing `@` in the composer as a file-cite shortcut (the `@query` is replaced by a **relative path**, without keeping `@`; Mod+L cites `path:line` or `path:start-end`; paperclip without a line cites the path only), paste/upload images stored under `$LOOP_HOME/loopspec/loops/<id>/inbox/` with absolute paths in the prompt, and `/` that inlines a local `SKILL.md`. Send and stop MUST share one circular stateful action button rather than render as two buttons. It MUST NOT implement voice input, embed a writable Monaco or LSP, embed the Cursor IDE Composer, or use the Cursor SDK.

The desktop Chat sidebar MUST default to 480px and MUST have a draggable separator constrained to 380–720px while preserving at least 520px for the workspace. Its width MUST persist locally, double-click MUST reset it, and keyboard left/right arrows MUST resize it. At 1200px viewport width or below the workspace MUST stack vertically and disable horizontal resizing.

Before send, the harness MUST read the cited lines from the task/loop cwd (default ±2 lines of context, cap about 80 lines per citation) and MUST inline them into the prompt. A path outside the workspace or a line past EOF MUST fail the send with a Chinese error. Clicking a citation in the transcript MUST open the read-only line view scrolled to that line. The same citation MUST work in F1 and in task chat.

Loop 详情 MUST provide a **read-only** line-numbered file view for **any file under the loop cwd**, including nested source files, not only git changes. The view MAY be Monaco with `readOnly: true` and MUST NOT attach LSP, completions, format-on-type, or save. Spec session MUST let the operator switch the left pane between the four-file spec editor (textarea) and this workspace view. Opening a git change, a tool-card path, an `@` file pick, or a file in that cwd listing MUST show this view. Clicking a line MUST only move the caret. **Mod+L** (⌘L on macOS, Ctrl+L elsewhere) MUST cite the current selection, or the current line if there is no selection, into the **current** Chat UI and focus the input. Typing in that view MUST NOT persist to disk. To verify a suspected defect the operator MUST send the citation through Chat so a coding agent returns a conclusion; the console MUST NOT be used to patch business files. 「在 Cursor 打开」 remains the way for a human to edit files themselves. Paths outside the cwd MUST be rejected.

A tool card MUST show the tool kind and the useful detail from the CLI event, at least: Read path + `totalLines` on complete (and whether the read exceeded the limit); Write/edit path + lines/bytes created or updated; Shell command summary + exit code with a clipped stdout snippet. The card MUST NOT dump the full file body or unbounded tool output into the transcript. Clicking a tool-card path MUST open the read-only line view, not spawn the IDE Agent. Tool cards MUST NOT change task `status`.

Progress text and tool cards MUST arrive over SSE (or equivalent push). The client MUST NOT rely on polling complete assistant lines for typewriter. Codex MAY fall back to whole-message bubbles when it has no partial deltas, but MUST still surface its item/tool events as cards when present.

While any task (or the main agent) is `running` or has a non-empty Chat queue, the Chat column MUST show an **agent status list** above the transcript: each row is task title, assignee/kind, model if known, and a one-line live activity derived from that worker's latest CLI `tool_call` or assistant summary (e.g. `Reading src/Auth.java`, `Explored 13 files, 1 search`). Clicking a row MUST select that session's Chat. The list MUST be computed from the same CLI JSON stream as tool cards — it MUST NOT read Cursor IDE agent UI state or `~/.cursor` transcripts. Stop/send still apply only to the selected row.

#### Scenario: Parallel agents appear in Chat
- **WHEN** Loop Apply 后两个 `f4` 任务同时 `running`，其一最新事件为 Read `src/A.java`
- **THEN** Chat 顶栏 MUST 列出两行（标题 + kind + 活状态）；其中一行 MUST 含 `Reading` 与 `src/A.java`；点另一行 MUST 切换到该任务对话

#### Scenario: Open console
- **WHEN** daemon 已在听且浏览器请求 `/`
- **THEN** 页面 MUST 先展示总览看板；无 loop 时提示用 New loop / `plan`

#### Scenario: Refresh returns to the dashboard
- **WHEN** 用户在 Loop 详情刷新页面
- **THEN** 页面 MUST 回到总览

#### Scenario: Open a loop
- **WHEN** 用户在循环页点击一张 loop 卡片
- **THEN** 系统 MUST `use` 该 loop 并进入 Loop 详情；无 trigger 则 spec 态，已执行则运行态当前段

#### Scenario: New loop from web
- **WHEN** 用户在循环页点 New loop
- **THEN** 表单 MUST 始终展示 Loop name、goal、服务端目录选择器与主 Agent 选择器；即使只有一个主 Agent 也 MUST 显示其选择器
- **WHEN** 用户提交合法且唯一的 kebab-case name、现有工作区、goal 与主 Agent
- **THEN** 系统 MUST 走 `plan --new`，列表中 MUST 出现以 name 为 ID 的新卡片且旧 loop 仍在，新 loop MUST 进入 spec 态且 MUST NOT 立刻 kick 任务，产物 MUST 位于所选工作区的 `loopspec/loops/<name>/`

#### Scenario: State API
- **WHEN** 客户端请求 `GET /api/state`
- **THEN** 响应 MUST 为 JSON，包含 `currentLoopId`、`loops`（含 `stages`、`currentStage`、`round`）与按 kind 分组的 `workers`，不得要求认证

#### Scenario: No takeover control
- **WHEN** 用户在任务或主 agent 上寻找接手终端
- **THEN** 页面 MUST NOT 提供该入口

#### Scenario: Attach API is gone as chat
- **WHEN** 客户端 `POST /api/attach`
- **THEN** 响应 MUST 为 410，中文说明改用 Chat UI

#### Scenario: Typewriter while running
- **WHEN** 任务 print-mode 正在产出 `assistant` delta
- **THEN** Chat UI MUST 在本轮结束前逐段追加可见文本，MUST NOT 等到完整 `result` 才第一次出现字

#### Scenario: Read tool shows line count
- **WHEN** stream 出现 `tool_call` completed 且为 `readToolCall`，`totalLines` 为 54
- **THEN** Chat UI MUST 显示该路径及已读 54 行，MUST NOT 把文件全文贴进气泡

#### Scenario: Tool start appears before complete
- **WHEN** stream 先出现 `tool_call` started（如 write 某路径）
- **THEN** Chat UI MUST 立刻出现该工具卡，完成后再补行数/结果摘要

#### Scenario: Send queues while running
- **WHEN** 任务 `running` 且用户在 Chat UI 再发送一句
- **THEN** 当前 pid MUST 仍在，该句 MUST 入队，MUST NOT `destroyForcibly`

#### Scenario: Stop cancels the current run
- **WHEN** 任务 `running` 且用户点停
- **THEN** 当前 `-p` 进程 MUST 结束，`workerId` MUST 仍在；若队列非空 MUST 接着用同一 session 跑下一句

#### Scenario: Read-only Monaco does not save
- **WHEN** 只读 Monaco 打开 `src/Auth.java` 且用户敲键
- **THEN** 磁盘上该文件 MUST 不变；发送 MUST NOT 把 Web 里的按键当补丁

#### Scenario: Cite a nested workspace file from spec chat
- **WHEN** loop cwd 为某仓库且存在 `src/foo/Bar.java`，用户在 spec 态 `@` 选该文件并单击第 10 行发送
- **THEN** 发给主 agent 的 prompt MUST 含该文件第 10 行附近原文；MUST NOT 要求该文件已出现在 git 改动里

#### Scenario: Cite a workspace line in F1 chat
- **WHEN** 用户在 F1 Chat UI 用 `src/Auth.java:88` 发送
- **THEN** 发给主 agent 的 prompt MUST 含该文件第 88 行附近原文；点气泡引用 MUST 打开只读行视图并滚到第 88 行

#### Scenario: Cite rejects a path outside the workspace
- **WHEN** 用户引用 `../../etc/passwd:1` 或行号超过文件长度
- **THEN** 发送 MUST 失败并中文说明，MUST NOT 拉起 agent

#### Scenario: Click a line does not cite
- **WHEN** 只读行视图打开 `src/Auth.java` 且用户单击第 88 行
- **THEN** 该行 MUST 仅成为当前行；Chat 输入框 MUST NOT 因此插入 `src/Auth.java:88`

#### Scenario: Shortcut cites the line
- **WHEN** 只读行视图打开 `src/Auth.java`、光标在第 88 行且用户按 Mod+L
- **THEN** Chat 输入框 MUST 获得焦点并含 `src/Auth.java:88`，MUST NOT 启动 IDE Agent

#### Scenario: Shortcut cites the selection
- **WHEN** 用户在只读行视图选中第 10–12 行并按 Mod+L
- **THEN** Chat 输入框 MUST 含 `src/Auth.java:10-12`

## ADDED Requirements

### Requirement: Loop detail is spec session then run workspace
Until `trigger.json` has `at` (or after `f3`–`f7` are `stale` and need a new design), Loop 详情 MUST be a **spec session** driven by a loop-spec skill: a four-file spec editor (`goal.md`, `spec.md`, `design.md`, `tasks.md`), a live DAG visualization of `tasks.md`, spec chat to the main agent, and a status of missing artifacts (apply-ready or blocked with Chinese reasons). It MUST provide **Loop Apply** (`POST /api/apply`) which writes the trigger only when `f1` and `f3` gates pass. Apply MUST be disabled (or fail in place) while blocked. The page MUST NOT require walking F1 then F2 then F3 as separate forms. The main agent MUST run from the loop workspace with write access, directly maintain the seven loop Markdown artifacts under `loopspec/loops/<loop-id>/`, and return ordinary user-facing text rather than a required supervisor JSON envelope. Spec chat turns MUST persist direct file updates into the editor and DAG and MUST NOT kick tasks. The operator MUST be able to edit those Markdown files directly; the next turn MUST see that text.

The daemon MUST exclusively own `state.json`, `trigger.json`, PID/session/worker identifiers, and task runtime status. The main agent MUST NOT Apply or launch tasks. It MAY write loop Markdown for technical design, verification, and decisions. It MUST NOT write business code itself. When the user asks for an implementation, the main agent MUST update `tasks.md` so a subagent can do it, and MUST NOT refuse as out of scope.

After execute, Loop 详情 MUST show the seven-stage run workspace: a stage strip of `F1`..`F7` with the current stage highlighted, badges, and `stale` marks. Selecting a stage MUST only change the in-page workspace. For the selected stage it MUST show a header with goal, `Fn · round N`, and **at most one** 「在 Cursor 打开」; the stage artifact or read-only file view; the Chat UI (main by default, selected task when focused); and that stage's DAG tasks with 完成 / 失败 (MUST NOT include 接手终端). 推进 calls `POST /api/stage/advance` and shows the Chinese reason on rejection. Editing an artifact calls `POST /api/stage/artifact`.

#### Scenario: New loop lands in spec session
- **WHEN** 用户新建 loop 后进入详情
- **THEN** 工作区 MUST 是 spec editor + DAG 可视化 + spec chat，MUST NOT 立刻 kick，MUST NOT 是扁平任务表

#### Scenario: Execute is refused with a reason
- **WHEN** spec 缺少成功标准或 DAG 不合法且用户点 Loop Apply
- **THEN** 页面 MUST 就地显示中文缺口，MUST 仍停在 spec 态，MUST NOT kick

#### Scenario: Spec chat reports gaps
- **WHEN** 标准仍缺且用户在 spec chat 发一轮
- **THEN** 主 agent 回复 MUST 能让人看见仍缺什么；Apply MUST 仍不可用；MUST NOT kick

#### Scenario: Loop Apply enters run workspace
- **WHEN** spec 已 apply-ready 且用户点 Loop Apply
- **THEN** 页面 MUST 进入运行态，`trigger.json` MUST 有 `at`，ready 的 `f4` 任务 MUST 并行 kick（多节点可同时 running）


#### Scenario: Spec chat updates the graph
- **WHEN** spec chat 一轮 turn 直接更新带 `stage` 的 `tasks.md`
- **THEN** DAG 可视化 MUST 在本页更新，editor 中的 `goal.md` / `spec.md` / `design.md` / `tasks.md` MUST 与磁盘一致，用户 MUST 看见普通文本回复而非必需的 JSON envelope

#### Scenario: Stage filters tasks and agents
- **WHEN** 已执行且用户点选 `F5`
- **THEN** 工作区与侧栏 MUST 只列 `stage=f5` 的任务，chat MUST 仍可切回主对话

### Requirement: Operator can mark task done or failed from the workspace
The stage task list MUST provide 完成 and 失败 actions that call `POST /api/done` and `POST /api/fail` for that task id, on any stage. 完成 MUST kick ready dependents immediately per loop-control-plane. These actions MUST be available even when observation left the task `pending`.

#### Scenario: Mark done from the stage list
- **WHEN** 操作者在 `f4` 工作区对 `t1` 点完成
- **THEN** `t1` MUST 为 `done`，其下游 ready 任务 MUST 开始跑

#### Scenario: Mark failed from the stage list
- **WHEN** 操作者对 `t1` 点失败
- **THEN** `t1` MUST 为 `failed`，loop 若无其它 running 则 `blocked`，观察不得改回 `running`
