## ADDED Requirements

### Requirement: Operator can run an agent session without a loop
The daemon MUST let the operator list discovered `SubAgent` kinds, create a new CLI session (kind, cwd, optional mode/model), resume an existing `workerId`, stream Chat, and stop the current print-mode turn, without creating or selecting a loop. Create/resume/observe MUST go through `SubAgentRegistry` only. Unknown kinds MUST fail in Chinese with registered kinds. A session identity MUST be `kind:nativeSessionId` once the CLI emits an id. Until then the daemon MAY use a pending local id. Chat MUST NOT require `currentLoopId`. If the operator omits cwd, the daemon MUST use the same default path as `GET /api/directories` with no `path`. Workspace file, git, search, and skills endpoints used by the Chat tab MUST accept `cwd` or `sessionId` and MUST NOT require `currentLoopId`. These capabilities MUST be exposed as daemon HTTP used by the Web console. This change MUST NOT require new `loopaide` CLI subcommands.

#### Scenario: Chat without a loop
- **WHEN** 本机已发现 `cursor`，操作者只选择该 agent 并开始对话
- **THEN** 系统 MUST spawn 该 kind 的 CLI session（cwd 为默认当前目录）并打开 Chat
- **AND** MUST NOT 要求先 `plan`、Loop Apply 或选择循环

#### Scenario: Workspace APIs without a loop
- **WHEN** 操作者在无 `currentLoopId` 时列出默认 cwd 的文件或 git 改动
- **THEN** 请求 MUST 成功并相对该 cwd 返回
- **AND** MUST NOT 要求 `taskId` 或活动 loop

#### Scenario: New kind does not change Chat flow
- **WHEN** 已注册并 discover 到的 `SubAgent` kind 被选为 session
- **THEN** 同一套 Chat spawn/resume/parse 路径 MUST 工作
- **AND** 控制流 MUST NOT 按 kind 分支

### Requirement: Session list is first-class
The daemon MUST persist an index of agent sessions (workerId, kind, cwd, timestamps) under `$LOOP_HOME`. Listing sessions MUST NOT be the loop task table. Each listed session MUST include the same one-line `activity` used by Chat observation so the Web list can render **blocked + detail** without opening the transcript. Stopping a turn MUST keep `workerId` so the next prompt can `--resume`.

#### Scenario: List includes waiting detail
- **WHEN** 某 session 有未回答 Ask，activity 为 `等待用户回答：范围？`
- **THEN** 列出 session 的响应 MUST 含该 activity
- **AND** MUST NOT 要求 loop 存在

#### Scenario: Resume after stop
- **WHEN** 某 session 已有 native id，操作者停当前轮后再发一句
- **THEN** 系统 MUST `--resume` 同一 sessionId，MUST NOT 无故新建 session
