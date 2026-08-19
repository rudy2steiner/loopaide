## ADDED Requirements

### Requirement: Waiting activity follows the session Ask
When deriving the one-line activity for an agent session, if that session ledger's last AskQuestion is unanswered, the activity MUST be `等待用户回答` plus the prompt (clipped). An Ask remains unanswered until a later **user** message is stored on that session, even if the CLI marked it skipped. Live tool activity such as `Reading path` MAY appear while no Ask is waiting. Activity MUST NOT claim waiting when the ledger has no unanswered Ask. The daemon MUST NOT scan Cursor or Codex home-directory session files.

The sidebar 历史 list MUST reuse this activity as the row **detail**, and MUST set **blocked** with the existing `waitingForUser` / stuck / failed rules (same as `agentStatusRows`). Listing MUST NOT require a loop.

#### Scenario: Skip still waits
- **WHEN** session 账本最后一张 Ask 的后续行是 `skipped=true` 且之后没有用户句
- **THEN** 该 session 的 activity MUST 为等待用户回答（含 prompt）
- **AND** 消息区 MUST 仍能渲染该 Ask 卡

#### Scenario: User reply clears waiting
- **WHEN** 操作者在 Web 对 Ask 点继续，用户句已写入同一 session
- **THEN** activity MUST 不再以「等待用户回答」开头
