## ADDED Requirements

### Requirement: Chat is a first-level console tab
The Web console MUST NOT copy the full `flywork-front` page. Only the **left sidebar** MAY follow `flywork-front` `Sidebar` structure. The chat workspace MUST remain loopaide's existing Cursor-style IDE split used by loop detail (`ide-split` + `WorkspaceView` + `ChatPanel` + `useResizableChat`). This change MUST NOT introduce flywork `.chat-main` as the only chat column or flywork `.right-panel` as the workspace.

Opening 聊天 MUST NOT require creating, selecting, or `use`-ing a loop, MUST NOT open loop detail, and MUST NOT add a `loopaide` CLI command as the way to start Chat.

The left sidebar MUST include: a top full-width **+ 新对话** control, first-level nav, then a scrollable **历史任务** list. Sidebar width MUST be about `clamp(170px, 15vw, 280px)` and MUST NOT use loopaide's 148px ide sidebar. First-level items in this change MUST be 聊天, 循环, and 总览 only. The current nav item MUST use a light accent highlight. This change MUST NOT add 技能, 工具, 定时任务, 管理后台, store switching, pinning, or the flywork user footer.

**+ 新对话** MUST start a new session with the first discovered agent and the default cwd from `GET /api/directories`. It MUST NOT call `plan` or create a loop.

The 历史任务 list MUST stay in the left sidebar. Rows MUST come from the session index, not the loop task table. Each row MUST show a leading icon, a truncated title (first user prompt, else kind or 「新对话」), and a selected/hover light background. The right slot MUST reuse existing **blocked + detail** (`agentStatusRows` / `waitingForUser` / `displayStatus`) instead of a pin. Clicking a row MUST open that session in the existing IDE chat workspace. This change MUST NOT implement pinning.

When 聊天 is selected, the main pane MUST reuse the current loop-detail workspace: left `WorkspaceView` (工作区 / git / 搜索 / 本地终端, cite into Chat) and right `ChatPanel` (Composer, Ask cards, tool cards, typewriter, resizable). The operator MUST be able to start talking after selecting one discovered agent. Loop name, goal, and Apply MUST NOT be required. The Chat column MUST NOT duplicate the full session list above the transcript.

Workspace cwd MUST default to the current path from `GET /api/directories`. Changing cwd MUST use that existing directory API, not a second file tree.

The transcript MUST display events from the session ledger. Opening or refreshing that Chat MUST NOT invent Ask cards from truncated CLI ndjson and MUST NOT drop Ask cards that exist on the ledger. Live typewriter and tool cards MUST arrive over SSE, and each shown SSE item MUST also be appended to the session file. The client MUST NOT keep a durable message store.

When the session has an unanswered AskQuestion (including CLI-skipped), the transcript MUST render the Ask card so the operator can continue in Web. The matching 历史任务 row MUST show blocked plus that waiting activity as detail.

Loop 详情里已有的主/任务 Chat MAY keep working unchanged in this change. It MUST NOT be the only way to talk to an agent.

#### Scenario: First-level Chat without loop
- **WHEN** 操作者点侧栏「聊天」或「+ 新对话」，选中一个已发现 kind，并发送一句
- **THEN** 主区 MUST 为现有工作区|Chat（左文件树，右 Composer）
- **AND** MUST NOT 强制进入循环详情、填写 loop 名或 goal
- **AND** MUST NOT 把工作区改成 flywork 右侧栏

#### Scenario: Sidebar history list
- **WHEN** 操作者已有两条 session，其中一条 activity 为 `等待用户回答：你希望可视化哪些内容？`
- **THEN** 左栏「历史任务」MUST 列出这两行（图标 + 标题）
- **AND** 等待的那行 MUST `blocked`（右侧阻塞点）且详情为该 activity
- **AND** 点另一行 MUST 打开对应 session，MUST NOT 要求 loop

#### Scenario: Reload matches disk
- **WHEN** 操作者看到带选项的 Ask 卡后刷新并再次打开「聊天」同一 session
- **THEN** 消息区 MUST 再显示同一张卡与同一组选项
- **AND** 侧栏对应行 MUST 仍为阻塞 + 同一详情
- **AND** MUST NOT 只在状态条等待而消息区没有卡
