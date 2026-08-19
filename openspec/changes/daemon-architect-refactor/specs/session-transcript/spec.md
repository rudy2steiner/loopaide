## ADDED Requirements

### Requirement: Session transcript is the Chat UI ledger
The daemon MUST persist Chat UI messages per native CLI session as append-only JSONL at `$LOOP_HOME/sessions/<sessionId>.jsonl` (LOOP_HOME override allowed). The sessionId MUST be the native id in `workerId` (`kind:sessionId`) and in CLI `--resume`. Each line MUST be one canonical event with `id`, `at`, `sessionId`, and `role` (`user` | `assistant` | `tool`). AskQuestion cards MUST be `role=tool` with `tool=askQuestion`, `callId`, `text`, and `questions` when the CLI emitted options. A later skip or completion for the same `callId` MUST be a second line. Restore MUST read the full file with no truncation window. The daemon MUST NOT use CLI ndjson as the Chat restore source. The browser MUST NOT persist the ledger. The ledger MUST NOT require a loop directory.

Until CLI `system.init` (or equivalent) provides a session id, events MUST append to `$LOOP_HOME/sessions/_pending-<localId>.jsonl`. On init the daemon MUST rename to `<sessionId>.jsonl` and update the session index. A new native id MUST start a new file and MUST NOT concatenate another session's lines into the Chat UI.

#### Scenario: User send is on disk before CLI replies
- **WHEN** 操作者发送一句且 CLI 尚未打出 `session_id`
- **THEN** 该用户句 MUST 已 append 到 pending 文件
- **AND** init 之后该文件 MUST 成为 `sessions/<sessionId>.jsonl`，用户句仍在

#### Scenario: Ask card is stored with options
- **WHEN** CLI 发出带 options 的 AskQuestion / interaction_query request
- **THEN** session jsonl MUST 出现含 `questions` 的 tool 行，即使随后 CLI skip
- **AND** skip MUST 另写一行同一 `callId` 且 `skipped=true`

### Requirement: Restore is by sessionId
`GET` of Chat events MUST take a `workerId` or native `sessionId`. Restore MUST replay the jsonl in order with the same in-memory Ask `callId` merge as live SSE. It MUST NOT fold Ask cards from truncated ndjson. If no session file exists, `events` MUST be empty. Refreshing and reopening the same session MUST show the same Ask cards and bubbles. Loop `target=main` MAY keep resolving to that loop's `mainWorkerId` for loop-detail Chat; the first-level Chat tab MUST NOT require it.

Existing loop `chat.jsonl` MAY remain on the loop-detail path. This change MUST NOT require importing it for the first-level Chat tab. After a session file exists, that tab's UI messages MUST append only to `$LOOP_HOME/sessions/<id>.jsonl`.

#### Scenario: Refresh keeps the Ask card
- **WHEN** 某 session 账本已有用户句、Ask 卡与助手句
- **AND** 客户端再次请求该 session 的消息
- **THEN** 响应 MUST 仍含那张 Ask（options 在）且顺序与文件一致

#### Scenario: Unknown session is empty
- **WHEN** 请求一个没有 jsonl 的 sessionId
- **THEN** `events` MUST 为空
