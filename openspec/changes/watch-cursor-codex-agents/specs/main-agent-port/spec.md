## ADDED Requirements

### Requirement: MainAgent is a separate replaceable interaction port
`plan`, `tick`, and main-agent chat MUST go through a `MainAgent` interface plus an in-process `MainAgentRegistry`. The main agent is replaceable the same way subagents are, but it is **not** a `SubAgent`: it orchestrates (goal, tasks, continues) and MUST NOT implement coding work. Adding a new main agent MUST mean: implement `MainAgent`, register it; MUST NOT require changes to Store, SubAgent kick/continue/接手, or CLI command names.

A `MainAgent` MUST expose:

- `kind()` — e.g. `cli-cursor`, `cli-codex`, later `agentscope`
- `discover()` — whether this main can be selected
- `turn(TurnRequest)` — input: loop id, goal, task snapshot, optional user message, mode `plan|tick|chat`; output: `SupervisorTurn` (`goal`, `tasks`, `continues`, `notes`, `assistantText`) plus streamed assistant tokens for chat
- `supportsPty()` — true only for CLI-backed mains that have an attachable session

`TurnRequest` MUST NOT include a mandate to edit repository files. The harness MUST apply `SupervisorTurn` to Store and then dispatch `continues` via `SubAgentRegistry`. It MUST refuse to bind any task to a CLI main's `mainWorkerId`.

v1 MUST register `CliCursorMainAgent` and `CliCodexMainAgent`, which MAY call the matching `SubAgent` only as **transport**. Using Cursor or Codex as the main agent MUST remain valid after other mains (including AgentScope) are added. A later `AgentScopeMainAgent` MUST implement `turn` in-process and MUST NOT implement `SubAgent`.

#### Scenario: Plan goes through MainAgent
- **WHEN** 用户 `loopaide plan "补测试"` 且选定 `cli-cursor`
- **THEN** harness MUST 调用 `MainAgentRegistry.get("cli-cursor").turn(plan, …)`，MUST NOT 在 plan 命令里写死 `agent -p`

#### Scenario: Codex as main is allowed
- **WHEN** 用户 `loopaide plan "补测试" --main codex`
- **THEN** 该 loop 的 `mainKind` MUST 为 `cli-codex`，plan/tick/chat MUST 走 Codex 主 session；任务 kick MUST 另开 session

#### Scenario: Swap main without changing subagents
- **WHEN** 注册 `agentscope` 主 agent 后用户把 loop `mainKind` 设为它
- **THEN** 随后 `plan`/`tick`/`chat` MUST 走该实现；已有任务的 Cursor/Codex `SubAgent` kick/接手 MUST 不变

#### Scenario: Main is not a coding worker
- **WHEN** 某 `MainAgent.turn` 的 `tasks[].` 试图使用主 session 当 worker
- **THEN** harness MUST 拒绝 bind，与 `SubAgent` 任务执行路径分开
