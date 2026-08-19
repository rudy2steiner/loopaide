## ADDED Requirements

### Requirement: Chat spawn uses SubAgent only
Creating, resuming, and parsing a Chat session MUST resolve the kind through `SubAgentRegistry` and MUST call that adapter's `spawn` / `resume` / `parseLine`. Orchestrator and Chat services MUST NOT branch on concrete kind names. Adding a registered `SubAgent` MUST NOT require Chat control-flow changes. `selectableAsSub` kinds MUST be choosable for a generic Chat session even when no loop task exists.

#### Scenario: Registry kind is enough
- **WHEN** 操作者为 Chat 选择已注册且 discovered 的 kind
- **THEN** harness MUST 用该 `SubAgent` spawn 或 resume
- **AND** MUST NOT 在 Chat 服务里写死 cursor/codex 命令行
