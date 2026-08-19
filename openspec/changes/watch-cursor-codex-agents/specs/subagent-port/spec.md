## ADDED Requirements

### Requirement: SubAgent is the only worker interaction port
Harness kick, continue, attach, stream observation, and PATH discovery MUST go through a `SubAgent` interface plus an in-process `SubAgentRegistry`. Orchestrator, daemon, and CLI MUST NOT branch on concrete kinds (`cursor`, `codex`, …) when launching or observing a task. `workerId` MUST be `<kind>:<nativeSessionId>` as defined by that adapter. Adding another subagent MUST mean: implement `SubAgent`, register it; MUST NOT require changes to plan/tick/continue/kick/attach control flow.

A `SubAgent` MUST expose:

- `kind()`
- `discover()` — PATH probe; missing binary is not an error until kick
- `selectableAsMain()` / `selectableAsSub()`
- `spawn(cwd, prompt)` — print-mode argv and env for a new session
- `resume(nativeSessionId, cwd, prompt)` — print-mode argv for the same session
- `attachPty(nativeSessionId, cwd)` — interactive PTY argv (no print-mode flags)
- `parseLine(line)` — optional structured event: bind session id, lastEvent, turn `done` / `failed` / ignore
- `formatWorkerId(nativeSessionId)` / `parseWorkerId(workerId)`

v1 MUST register `CursorSubAgent` and `CodexSubAgent`. Unknown `assignee` MUST fail in Chinese listing registered sub kinds. v1 MUST NOT load adapters from extra jars or network plugins.

#### Scenario: Kick dispatches by registry
- **WHEN** 任务 `assignee=codex` 且用户 `kick`
- **THEN** harness MUST 调用 registry 中 `kind=codex` 的 `spawn`/`resume`，MUST NOT 在 orchestrator 里写死 `codex exec`

#### Scenario: Unknown kind is rejected
- **WHEN** 任务 `assignee=claude` 且 registry 未注册 `claude`
- **THEN** kick/assign MUST 失败并列出已注册 kind，任务不得变为 `running`

#### Scenario: New adapter does not change kick flow
- **WHEN** 实现并注册一个新的 `SubAgent`（例如 `claude`）后用户 `assign t1 claude` 再 `kick`
- **THEN** 同一套 kick/continue/attach/observe 路径 MUST 走该 adapter，不得改 orchestrator 分支

### Requirement: Cli main agents may use SubAgent only as transport
When `loop.mainKind` is `cli-cursor` or `cli-codex`, that `MainAgent` MAY call the matching `SubAgent` spawn/resume/attachPty/parseLine to carry the supervisor JSON. Tasks MUST still get a different native session id than `loop.mainWorkerId`. A non-CLI `MainAgent` MUST NOT be registered as a `SubAgent`.

#### Scenario: Main and sub share Cursor transport
- **WHEN** `mainKind=cli-cursor` 且任务 `assignee=cursor`
- **THEN** 传输都可经 `CursorSubAgent`，任务 `workerId` MUST 不等于 `mainWorkerId`

### Requirement: Cursor and Codex adapters keep their CLI contracts
`CursorSubAgent` MUST keep existing Cursor CLI flags and `system.init.session_id` bind. `CodexSubAgent` MUST keep `codex exec --json` / `exec resume` and `thread.started.thread_id` bind. Neither adapter MAY scan provider session directories or invoke the Cursor IDE / SDK.

#### Scenario: Cursor adapter still uses stream-json
- **WHEN** `CursorSubAgent.spawn` 被调用
- **THEN** argv MUST 含 `-p --trust --output-format stream-json`，MUST NOT 含 `--force`/`--yolo`，MUST NOT 调用 `create-chat`

#### Scenario: Codex adapter still uses exec json
- **WHEN** `CodexSubAgent.spawn` 被调用
- **THEN** argv MUST 为 `codex exec --json`，MUST NOT 含 sandbox bypass
