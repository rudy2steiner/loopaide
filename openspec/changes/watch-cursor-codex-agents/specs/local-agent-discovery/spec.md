## ADDED Requirements

### Requirement: Discover local agent CLIs from PATH
The system SHALL discover local agents by calling `discover()` on every registered `SubAgent`. v1 registers `cursor` (resolves to `agent` if present else `cursor-agent`) and `codex` (resolves to `codex`). Each discovered entry MUST include `kind`, absolute `bin`, and `available=true`. Other PATH binaries such as `claude` MAY be reported as unsupported (`available=false`) until a `SubAgent` exists for that kind, and MUST NOT be selectable as `mainAgent` or task `assignee`. Discovery MUST NOT require the Cursor IDE.

#### Scenario: Both cursor and codex installed
- **WHEN** PATH 上有 `agent` 与 `codex`
- **THEN** 发现结果 MUST 包含 `cursor` 与 `codex` 两条，且 `cursor.bin` 为 `agent` 的绝对路径

#### Scenario: Only cursor-agent alias
- **WHEN** PATH 上没有 `agent` 但有 `cursor-agent`，没有 `codex`
- **THEN** 发现结果 MUST 只包含可选主 agent `cursor`，`bin` 为 `cursor-agent`

### Requirement: First plan selects a main agent
The first command that creates a loop (`plan "<goal>"` or `loopaide "<goal>"`) MUST select `mainAgent` before writing state, using this order: explicit `--main` / request field; else the sole discovered selectable kind; else an interactive numbered prompt when stdin is a TTY; else fail asking for `--main`. The selected kind MUST be in the discovered selectable set. The selected `mainAgent` is the orchestrator, not the default task worker.

#### Scenario: Auto-select single agent
- **WHEN** 只发现 `codex` 且用户 `loopaide plan "补测试"` 未传 `--main`
- **THEN** loop `mainAgent` MUST 为 `codex`，输出 MUST 说明已自动选择，并继续 plan

#### Scenario: Interactive pick
- **WHEN** 发现 `cursor` 与 `codex`，stdin 为 TTY，用户 `loopaide plan "补测试"` 未传 `--main` 并输入 `1`
- **THEN** 系统 MUST 打印中文编号列表，并把对应 kind 写入 `mainAgent`

#### Scenario: Non-TTY requires flag
- **WHEN** 发现多种 agent 且 stdin 非 TTY，用户 `plan "x"` 未传 `--main`
- **THEN** 命令 MUST 非 0 退出并要求 `--main`

#### Scenario: Explicit main not installed
- **WHEN** 用户 `loopaide plan "x" --main cursor` 但 PATH 上没有 `agent`/`cursor-agent`
- **THEN** 系统 MUST 拒绝创建 loop

### Requirement: List discovered agents on demand
`loopaide agents` and `GET /api/agents` MUST return the current discovery snapshot and, if a loop exists, the selected `mainAgent`. They MUST work without an active loop.

#### Scenario: Agents with no loop
- **WHEN** 没有活动 loop 时执行 `loopaide agents`
- **THEN** 输出 MUST 列出本机发现的 agent，不得要求先创建 loop
