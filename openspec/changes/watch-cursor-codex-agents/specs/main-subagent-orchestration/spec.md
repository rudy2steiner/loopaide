## ADDED Requirements

### Requirement: Main agent confirms goal and generates the loop
`plan` MUST create a loop if none exists (discover + select main agent + store `goal`), then resume or create **that loop's** main agent session. `plan --new` MUST create a different loop and a different main session. A bare `loopaide "<goal>"` MUST behave as `loopaide plan "<goal>"`. After the main agent returns parseable JSON, the harness MUST write `goal` if provided and MUST upsert `tasks[]` on **that** loop. The harness MUST then **deterministically** kick every **ready** task in parallel: `pending`, non-empty prompt, discovered assignee, `control=harness`, worker id not `loop.mainWorkerId`, and every `dependsOn` id is `done`. Kick MUST open a distinct session per task. If the loop already has `maxRunning` (default 4) tasks in `running`/`stuck`/`human`, or the daemon-global `LOOP_MAX_RUNNING` (default 8) is reached, remaining ready tasks MUST stay `pending` without calling the main agent. `plan` MUST NOT wait for a later `tick` to start ready tasks. `plan` MUST NOT bind any generated task to that loop's `mainWorkerId`. Missing `dependsOn` MUST be treated as `[]`.

#### Scenario: First plan creates loop and tasks
- **WHEN** 尚无活动 loop 且用户 `loopaide plan "补登录测试"`（或 `loopaide "补登录测试"`）
- **THEN** 系统 MUST 创建 loop、选定主 agent、拉起主 agent，并把返回 JSON 里的 tasks 写入 loop

#### Scenario: Plan does not assign work to main session
- **WHEN** 主 agent JSON 某任务想使用与 `mainWorkerId` 相同的 session
- **THEN** harness MUST 拒绝该 bind，任务保持未绑定或 `failed`，并记录中文原因

#### Scenario: Plan kicks pending tasks without another tick
- **WHEN** 主 agent `plan` 返回 `tasks: [{ "id": "t1", "title": "补测试", "assignee": "cursor", "prompt": "补登录测试" }]`
- **THEN** harness MUST 写入该任务并立刻 `spawn`，MUST NOT 为了启动 t1 再调用一次 `MainAgent.turn`

#### Scenario: Independent tasks run in parallel
- **WHEN** plan 返回 t1、t2，二者 `dependsOn` 均为空、prompt 非空、assignee 已发现
- **THEN** harness MUST 同时 spawn 两条独立 session，两条任务均为 `running`

#### Scenario: Dependent task waits
- **WHEN** t3 的 `dependsOn` 为 `["t1","t2"]` 且 t1 尚未 `done`
- **THEN** t3 MUST 保持 `pending`，MUST NOT spawn；t1 与 t2 `done` 后 daemon MUST 再 kick t3，MUST NOT 为此再问主 agent

#### Scenario: Orthogonal work may run in parallel
- **WHEN** plan 返回「后端 API」assignee=cursor 与「文档」assignee=codex，且二者 `cwd` 或不重叠路径表明正交、`dependsOn` 均为空
- **THEN** harness MUST 并行 spawn 两条 session

#### Scenario: Conflicting work stays one subagent
- **WHEN** 主 agent 判断登录实现与登录测试会改同一模块
- **THEN** plan JSON MUST 把它们放在同一条 task（一个 prompt、一个 session），MUST NOT 拆成两条 harness 任务再靠 `dependsOn` 串行

#### Scenario: Cost and responsibility pick assignee
- **WHEN** 主 agent 拆出核心实现与样板文档两条正交任务
- **THEN** 两条 MUST 可以有不同的 `assignee`；harness MUST 按各自 kind kick，MUST NOT 强制所有任务使用 `defaultSubAgent`

### Requirement: Tick feeds progress to main and applies continues
`tick` MUST snapshot merged task status, resume the main agent with that snapshot, parse JSON `continues[]`, and for each item resume the bound subagent with `continues[].prompt`. Unknown `taskId` MUST be skipped with a note. Tasks that are `done` or user-marked `failed` MUST NOT be continued. Tasks with `control=human` MUST NOT be continued or kicked. If `loop.mainControl=human`, `tick` and `plan` MUST refuse. Explicit `loopaide tick` / `POST /api/tick` MUST call the main agent even if the daemon would not have flagged `needsJudgment`.

#### Scenario: Stuck task gets continue from main
- **WHEN** 任务 `t1` 为 `stuck` 且已 bind 且 `control=harness`，主 agent tick 返回 `continues: [{ "taskId": "t1", "prompt": "继续跑测试并修失败" }]`
- **THEN** harness MUST 对该 subagent resume 并送出该 prompt，任务回到 `running`

#### Scenario: Tick skips taken-over task
- **WHEN** 任务 `t1` 的 `control=human` 且主 agent 返回对该 id 的 continue
- **THEN** harness MUST 不 resume 该 subagent，并记录「人工接管中」

#### Scenario: Tick refuses while main is in terminal
- **WHEN** `loop.mainControl=human` 且用户 `loopaide tick`
- **THEN** 命令 MUST 拒绝，不得 resume 主 session

### Requirement: Watch runs a deterministic pump and only ticks when judgment is needed
`watch` MUST, for each non-archived loop, run a daemon pump: refresh observation, derive loop status, and kick **ready** pending tasks in parallel up to `maxRunning`. It MUST NOT call `MainAgent.turn` on a loop whose tasks are all `running` (not stuck) or all `done`, or whose only remaining work is pending-with-prompt waiting on `dependsOn` or the concurrency cap. It MUST call `tick` on a loop if and only if `needsJudgment` is true: at least one observation-derived `stuck` or `failed` task with `control=harness`. User-marked `done`/`fail` MUST NOT by themselves trigger an automatic tick. `mainControl=human` MUST skip that loop's tick but MUST still observe.

#### Scenario: Watch does not wake main while work is running
- **WHEN** 用户 `loopaide watch` 且某 loop 两个任务均为 `running`、未超时
- **THEN** 系统 MUST 继续观察，MUST NOT resume 该 loop 的主 session

#### Scenario: Watch kicks pending without main
- **WHEN** `watch` 期间任务 `t2` 为 `pending` 且已有 prompt、`control=harness`
- **THEN** harness MUST spawn `t2`，MUST NOT 为此调用主 agent

#### Scenario: Watch ticks only stuck loops
- **WHEN** loop A 任务 `stuck` 且 `control=harness`，loop B 任务均 `running`
- **THEN** 系统 MUST 只对 A 做 `tick`，MUST NOT resume B 的主 session

#### Scenario: Tool call does not wake main
- **WHEN** 某任务 stream 出现 `tool_call.started` 且任务仍为 `running`
- **THEN** Store MUST 更新 `lastEvent`，MUST NOT 调用 `MainAgent.turn`

#### Scenario: Watch ticks every running loop
- **WHEN** 用户 `loopaide watch` 且存在两个 `running` loop 且两者都 `needsJudgment`
- **THEN** 系统 MUST 分别 resume 两条主 session 做 tick，直到被中断或全部不再需要判断

### Requirement: Manual continue bypasses main
`continue <task-id> [text]` MUST resume the bound subagent with the given text, or with a default Chinese prompt `继续完成该任务` when text is omitted. It MUST NOT call the main agent. It MUST refuse if `control=human`.

#### Scenario: Human continue
- **WHEN** 任务已 bind、`control=harness` 且用户 `loopaide continue t1 把断言改成精确匹配`
- **THEN** 系统 MUST 只 resume 该 subagent，不得再跑 `plan`/`tick`

### Requirement: Web chat with main agent applies supervisor JSON
Sending a chat message to the main agent MUST resume or create `mainWorkerId` with that text (same stream-json / `--json` as `plan`). Assistant text MUST be appended to `$LOOP_HOME/main-chat.jsonl`. If the terminal stream event contains parseable supervisor JSON, the harness MUST apply it with the same upsert rules as `plan`/`tick`. If there is no parseable supervisor JSON, chat MUST still succeed and MUST NOT mutate `tasks[]`. A first chat message with no active loop MUST behave as `plan "<text>"`. Chat MUST refuse while `loop.mainControl=human`.

#### Scenario: Chat creates loop
- **WHEN** 尚无活动 loop 且用户在 Web 对话里发送 `补登录测试`
- **THEN** 系统 MUST 创建 loop 并拉起主 agent，行为与 `loopaide plan "补登录测试"` 相同

#### Scenario: Chat still applies tasks JSON
- **WHEN** 主 agent 对话本轮 `result` 含合法 `tasks`
- **THEN** harness MUST upsert 这些任务，且气泡里 MUST 能看到 assistant 文本

#### Scenario: Chat without JSON does not fail
- **WHEN** 主 agent 对话本轮只有自然语言、没有监督 JSON
- **THEN** 对话 MUST 成功落库，已有任务 MUST 保持原样

#### Scenario: Chat refuses while main is in terminal
- **WHEN** `loop.mainControl=human` 且用户再发对话
- **THEN** 系统 MUST 拒绝并提示先结束主 agent 终端接管

### Requirement: Main agent JSON parse failure does not mutate tasks
If the main agent's stdout cannot be parsed into the v1 JSON schema, `plan`/`tick` MUST exit non-zero, MUST leave `tasks[]` unchanged, and MUST store a Chinese parse error on the loop notes.

#### Scenario: Garbage stdout
- **WHEN** 主 agent 本轮输出不含合法 JSON
- **THEN** 已有任务 MUST 保持原样，命令非 0 退出
