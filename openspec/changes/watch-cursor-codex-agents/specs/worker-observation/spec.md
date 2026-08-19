## ADDED Requirements

### Requirement: Observation comes only from launched CLI JSON streams
The system SHALL observe workers exclusively by feeding each launched process stdout line to that worker's `SubAgent.parseLine`. Cursor's adapter MUST parse `--output-format stream-json`. Codex's adapter MUST parse `codex exec --json`. The system MUST NOT read `~/.cursor/chats/**/store.db`, MUST NOT read `~/.codex/sessions/**/*.jsonl`, and MUST NOT scan `~/.cursor/projects/*/agent-transcripts`. Orchestrator MUST NOT switch on kind to classify events.

#### Scenario: Cursor session id from stream init
- **WHEN** Cursor 子进程 stdout 出现 `{"type":"system","subtype":"init","session_id":"8d8a12cb-aa45-4bf4-b93f-36ee8c58c225"}`
- **THEN** 该 worker `id` MUST 为 `cursor:8d8a12cb-aa45-4bf4-b93f-36ee8c58c225`

#### Scenario: Codex session id from thread.started
- **WHEN** Codex 子进程 stdout 出现 `{"type":"thread.started","thread_id":"0199a213-81c0-7800-8aa1-bbab2a035a53"}`
- **THEN** 该 worker `id` MUST 为 `codex:0199a213-81c0-7800-8aa1-bbab2a035a53`

#### Scenario: Do not scan on-disk sessions
- **WHEN** 本机存在 `~/.cursor/chats/**/store.db` 或 `~/.codex/sessions/**/*.jsonl` 或 IDE `agent-transcripts`
- **THEN** `status` / `/api/state` MUST NOT 把这些文件列为 worker；只列出本 harness 已拉起并吃过 JSON stream 的 session

### Requirement: Stream reader updates harness state
A harness-owned reader MUST consume each launched CLI stdout line by line, ignore malformed lines, ignore unknown event fields, append the raw line to `$LOOP_HOME/logs/<id>.ndjson`, and write the latest parsed event into loop/task state (`lastEvent`, `updatedAt`, optional `lastTool`). `--stream-partial-output` MUST NOT be required in v1.

#### Scenario: Tool call is visible without scanning chats
- **WHEN** Cursor stream 出现 `{"type":"tool_call","subtype":"started",...}`
- **THEN** 对应任务的 `lastEvent` MUST 为 `tool_call.started`，且 MUST NOT 去打开 `store.db`

#### Scenario: Unknown event is ignored
- **WHEN** stream 中出现未知 `type`
- **THEN** reader MUST 跳过该行并继续，不得把任务标为 `failed`

### Requirement: Classify worker activity from stream plus pid
The system MUST classify each managed worker as `running`, `idle`, `stuck`, or `done` using pid plus the adapter's `parseLine` signals:

- Reader/child `pid` still alive and no terminal stream event from the adapter → `running`
- Adapter terminal success (Cursor `type=result` subtype `success` `is_error=false`, or Codex `type=turn.completed`) → `done`
- Adapter failure signal (Cursor non-zero exit or `is_error=true`, Codex `turn.failed` or top-level `error`) → failed signal (`failed` on the bound non-terminal task)
- Bound to a non-terminal task and no new parsed stream event for 5 minutes (or `LOOP_STUCK_MS`) → `stuck`
- Process exited 0 without a terminal success event → `idle`

#### Scenario: Live pid is running
- **WHEN** 某任务的 CLI 子进程 pid 仍在，且尚未收到 Cursor `result` 或 Codex `turn.completed`
- **THEN** 该 worker 分类 MUST 为 `running`

#### Scenario: Cursor result completes the turn
- **WHEN** Cursor stream 出现 `{"type":"result","subtype":"success","is_error":false}`
- **THEN** 该 worker 分类 MUST 为 `done`

#### Scenario: Codex turn.completed completes the turn
- **WHEN** Codex stream 出现 `{"type":"turn.completed"}`
- **THEN** 该 worker 分类 MUST 为 `done`

#### Scenario: Bound worker goes stuck
- **WHEN** 任务已 bind、非终态、且超过 stuck 阈值没有新的 JSON stream 事件
- **THEN** 该 worker 与任务观察状态 MUST 为 `stuck`

### Requirement: Only managed workers appear in snapshots
Observation snapshots MUST include each loop's main agent worker and workers bound to that loop's tasks. A main session MUST be labeled with its loop id and MUST NOT count as a task worker for that loop's completion.

#### Scenario: Unmanaged local chats are invisible
- **WHEN** 用户在别处手动跑了 `agent -p`，loopaide 并未拉起它
- **THEN** `status` / `/api/state` MUST NOT 列出该 session

#### Scenario: Main session always visible
- **WHEN** `loop.mainWorkerId` 已绑定
- **THEN** 状态里 MUST 仍能看到该 worker，且标记为主 agent
