## MODIFIED Requirements

### Requirement: Print-mode is the only worker connection
Kick, continue, and Chat UI sends MUST launch Cursor with `-p --output-format stream-json --stream-partial-output` (plus existing `--trust --workspace`). Codex MUST keep `exec --json`. The harness MUST NOT open an interactive PTY (`attachPty`, no `-p`) as a way for the operator to talk to a session.

`POST /api/attach` (and CLI `attach`) MUST fail with HTTP 410 (or non-zero) and a Chinese message that Chat UI replaced takeover. It MUST NOT spawn a PTY.

Binding a task worker equal to `loop.mainWorkerId` MUST still be rejected.

#### Scenario: Cursor spawn streams partial output
- **WHEN** harness kick 或 Chat UI 发送拉起 Cursor
- **THEN** argv MUST 含 `-p`、`--output-format stream-json`、`--stream-partial-output`，MUST NOT 含交互式无 `-p` 的 resume

#### Scenario: Attach is retired
- **WHEN** 用户 `POST /api/attach` 或 `loopaide attach`
- **THEN** 命令 MUST 失败（410），MUST NOT 启动 PTY

#### Scenario: Task cannot bind the main session
- **WHEN** 用户把某任务 bind 到 `loop.mainWorkerId`
- **THEN** 命令 MUST 失败，并说明任务不能占用主 agent

### Requirement: Follow-up queues instead of killing the run
When the operator sends a Chat UI / `continue` prompt and the target already has a live print-mode pid, the harness MUST enqueue the prompt and MUST NOT destroy that process. After the current run emits a terminal stream event or the process exits (including after 停), the harness MUST start the next queued prompt with `--resume` of the same native id.

停 MUST signal the current print-mode process (not `destroyForcibly` as the default) and MUST NOT clear `workerId`. If the queue is non-empty after stop, the next item MUST run.

#### Scenario: Send while running queues
- **WHEN** 任务 pid 仍活且用户发送一句
- **THEN** 该 pid MUST 仍在，新 prompt MUST 入队，MUST NOT 立刻再 spawn `--resume`

#### Scenario: Queue drains after result
- **WHEN** 当前轮 `type=result` 成功且队列中还有一句
- **THEN** harness MUST `--resume` 同一 native id 跑那一句

#### Scenario: Stop keeps the session
- **WHEN** 用户对 running 任务点停
- **THEN** 当前 `-p` MUST 退出，`workerId` MUST 仍在
