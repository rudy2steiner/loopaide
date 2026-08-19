## Why

现在人机入口绑在 **loop 角色**上：先有循环，才有「主对话 / 任务 Chat」，账本还按 `chat.jsonl` + 截断 ndjson fold。要跟某个 Cursor/Codex 把活干完，必须走进 F1–F7。刷新对话还不稳。

先做通用 **agent 管理**：侧栏一级「聊天」，选一个已注册 CLI agent 即可在现有 Chat+工作区里把活干完。Loop 编排本 change **不做**；循环详情可留着但不挡这条路。

同一轮仍要：session 账本按 native `sessionId` 存和恢复；生产 bean 一套 Spring 注册，测试走 Spring Test。交付面是 **daemon HTTP + Web**，本 change 不加、不改 picocli 子命令。

## What Changes

- 新增 **Agent session**：以 `workerId = kind:sessionId` 为身份。发现、新建、resume、停、列当前 session，全部走 `SubAgent` 端口，不要求先 `plan` / Loop Apply。
- 新增 **通用 Chat**：只借 flywork-front **左栏**（`+ 新对话` / 聊天·循环·总览 / 历史任务）。主区仍用现有 Cursor 式 `ide-split`：左 `WorkspaceView`、右 `ChatPanel`。不抄 flywork 中栏/右栏。历史行右侧复用阻塞+详情。
- 新增 **session 账本**：`sessions/<sessionId>.jsonl` 按 session 存，不按 loop 角色。用户句 / Ask / 工具卡 / 完整助手气泡同一文件；打开/刷新读全文。不再 `foldAskQuestions`。
- 修改 **存储根**：账本落在 harness home（如 `$LOOP_HOME/sessions/`），**不**以 `loopspec/loops/<loopId>/` 为前提。以后 loop 若要复用，只是指向同一个 sessionId。
- 统一 **Spring bean 注册**：能扫描的用 `@Component`；`@Bean` 只留给 WebSocket / 绑 localhost / 暂时手组装的适配器。去掉生产 `@ConditionalOnMissingBean`。

## Capabilities

### New Capabilities

- `agent-session`: 发现、创建、resume、停止、列出 CLI agent session；不依赖 loop。
- `session-transcript`: 按 native sessionId 存储与恢复 Chat 消息。
- `spring-wiring`: 生产 bean 一套 stereotype；测试不靠生产侧 `ConditionalOnMissingBean`。

### Modified Capabilities

- `cli-web-surfaces`: 左栏用 flywork 侧栏结构；聊天主区 MUST 仍是现有工作区|Chat；历史行 MUST 展示阻塞与详情。
- `subagent-port`: Chat 的 spawn/resume/parse MUST 只走 `SubAgent`；加一种 agent MUST 不改 Chat 控制流。
- `worker-observation`: 「等待用户回答」MUST 来自该 session 账本里未回答的 Ask；Chat 列表的 blocked/详情 MUST 用同一套判定。

## Impact

- **Daemon HTTP**：agent session API（list/create/chat/stream/stop）；账本 `$LOOP_HOME/sessions/`；消息按 sessionId 读；文件/git/skills/搜索可按 cwd 或 sessionId，不要求 `currentLoopId`。一级「聊天」删 fold / persistMainAsk。
- **Web**：左栏参考 flywork `Sidebar`；聊天主区沿用现有 Loop 详情 IDE（工作区 | Chat）。不抄 flywork 右栏。循环详情本 change 可不切。
- **适配器**：仍只吃 CLI agent 的 JSON stream（Cursor/Codex 进程）；不扫厂商 session 目录。
- **loopaide CLI**：本 change 不新增子命令、不改 TUI；现有 `plan`/`tick` 等可继续打旧 API。

## 非目标

- 本 change 不改 F1–F7、Loop Apply、任务 DAG kick、主 agent 禁止写业务代码等 loop 规则。
- 不做气泡时间线、钉选、技能/工具/定时/管理后台/店铺底栏。不把聊天主区改成 flywork 中栏+右栏。侧栏历史列表在范围内。
- 不从 Cursor/Codex 家目录倒原生 transcript。
- 不把 ndjson 当气泡；不在浏览器存消息。
- 不引入 Spring Data / Security / Cloud；不换测试栈。
- 不拆 `ApiController` 成 REST 资源树；不加 jar/网络插件加载 agent。
- 不为「任意」去实现尚未注册的 kind（如 claude）；任意 = 已 `discover()` 且已注册的 `SubAgent`。
- 本 change 不做 loopaide CLI / TUI 的 agent session 命令；先把后端与 Web 交互做顺。
