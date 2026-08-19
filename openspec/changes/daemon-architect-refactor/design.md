## Context

产品入口今天是 loop：选循环 → 主对话或某个 `taskId` Chat。`SubAgent`（cursor/codex）其实已经是通用 worker 端口，但 Chat、账本、`GET /api/logs` 都从 `currentLoopId` + `target=main|taskId` 出发。没有 loop 就没法正经跟一个 agent 把活干完。

账本还有第二层错位：UI 身份是 `sessionId`，磁盘却是 `chat.jsonl` + 截断 ndjson fold。

本设计把 **agent session** 提成一等公民。Loop 可以以后把 `mainWorkerId` / `task.workerId` 指过来，本 change 不实现编排。

## Goals / Non-Goals

**Goals:**

- 发现本机已注册 agent，选一个 kind 即可创建或 resume session（cwd 默认当前目录，mode/model 沿用 Composer），用同一套 Chat 做到停/队列/Ask/工具卡。
- 账本按 `sessionId` append-only；刷新稳定；Ask 与用户句同文件。
- 加一种 CLI agent = 实现并注册 `SubAgent`，Chat 与 session API 不改。
- 生产 `@Component` + Spring Test，不为测试写 `@ConditionalOnMissingBean`。
- 只做 daemon HTTP 与 Web；loopaide 命令行本 change 不动。

**Non-Goals:**

- Loop 七段、Apply、DAG、watch tick、主 vs 子职责。
- 技能 / 工具 / 定时任务 / 管理后台、店铺切换、用户底栏、钉选；扫描厂商 session 目录；flywork 中栏 Chat + 右栏面板。侧栏「历史任务」列表（点行切 session）在范围内。主区工作区模式沿用 loopaide 现有 IDE。
- 未注册 kind 的自动接入。
- 新的 `loopaide` 子命令 / TUI 入口（以后可包同一套 HTTP）。

## Decisions

### D0. 先 agent，后 loop

最小闭环（**仅 HTTP + Web**）：打开一级「聊天」→ 选 agent → Chat SSE + 左侧工作区 → 停/再发 → 刷新仍在。不经过 `plan`，也**不**加 `loopaide` 子命令。

循环详情里的 Chat 本 change 可先不动。实现不得要求 loop 存在。

### D0.1 先 Web，后 loopaide CLI

本 change 的操作者路径是浏览器打 daemon（`127.0.0.1:8787` / Vite 代理）。`loopaide` picocli / TUI 保持原样。Cursor/Codex **agent 二进制**仍由 `SubAgent` 拉起，那不是 loopaide CLI。

### D1. 身份与路径

- 身份：`workerId = kind:sessionId`（已有）。
- 账本：`$LOOP_HOME/sessions/<sessionId>.jsonl`（及 `index.json`：kind、cwd、createdAt、lastAt、pending）。
- **不**写在 `loopspec/loops/<loopId>/` 下。Loop 以后只存指针。

Pending：尚无 `session_id` 时写 `_pending-<localId>.jsonl`，`system.init` 后 rename。

### D2. 只走 SubAgent

创建/resume/观察/PTY 规格只调 `SubAgentRegistry`。禁止在 Chat/session 服务里 `if (kind.equals("cursor"))`。`MainAgent` 本 change 不扩展；通用聊天不是监督 turn。

### D3. 磁盘 append-only，读时合并

与前版相同：Ask started + skip 两行同 `callId`；恢复用与直播相同的 merge。禁止 ndjson fold、禁止截断窗口当 UI。

助手落盘为整段气泡；打字机只 SSE。

### D4. ndjson 仍 debug

原始 CLI 行可写 `$LOOP_HOME/sessions/<sessionId>.ndjson` 或 `logs/<sessionId>.ndjson`，不参与 `GET` 消息列表。

### D5. 等待态从该 session 账本来

最后一张未回答 Ask（skip 不够）→ `等待用户回答：<prompt>`。与是否属于某个 loop 无关。

Chat 列表的 **阻塞 + 详情** 复用现有 Web 逻辑，不新写一套；画在侧栏历史行右侧，不另做图钉：

- 行模型即 `agentStatusRows`：`blocked` + `activity`（详情）。
- `blocked`：`waitingForUser(activity)`，或该 session 失败/卡住。
- 详情：同一条 activity；label 仍走 `displayStatus`/`loopAttention`（等待回答 / 失败 / 卡住 / 对话排队 / 阻塞）。
- 数据源是 session 账本与 index，**不是** loop 任务表。

### D6. Web：左栏用 flywork，主区仍是现有 Cursor 工作区

**不要整页抄 flywork。** 只复用左栏；聊天工作区继续用 loopaide 循环详情那套 IDE（`ide-split` + `useResizableChat`），不是 flywork 的 `.chat-main` + `.right-panel`。

**左栏**（可直接按 flywork `Sidebar.tsx` / `Sidebar.css` 结构）：

- 宽 `clamp(170px, 15vw, 280px)`，column + 历史 `flex:1` 滚动。不要用 `.shell-ide` 的 148px。
- 顶：`+ 新对话`。默认已发现 agent + 当前目录，开新 session，不 `plan`。
- 导航：聊天、循环、总览。当前项浅高亮。点聊天不 `use` loop。不做技能/工具/定时/管理后台。
- 「历史任务」列表：图标 + 标题省略；右侧 **阻塞点 + 详情**（不是图钉）。点行切 session。切循环/总览只换主区。

**主区（选中聊天时）** 沿用现有一级工作区模式：

- 左：`WorkspaceView`（工作区 / git / 搜索 / 终端、⌘L 引用）
- 右：现有 `ChatPanel`（Composer、Ask、工具卡、打字机），可拖宽
- 选 agent（默认第一个）即可发。不填 loop name/goal，不 Apply。
- Chat 栏不再叠全量 session 列表。

cwd 默认 `GET /api/directories`；文件/git/skills/搜索按 cwd 或 sessionId，不要求 `currentLoopId`。循环详情 Chat 本 change 可不迁。

### D7. 生产 `@Component`，测试走 Spring Test

同前：`@Bean` 仅 WebSocketConfigurer、localhost customizer、暂时手组装的适配器图。测试 `@WebMvcTest`+`@MockBean` 或 `@Primary`。

## Risks / Trade-offs

- [与现有 loop Chat 双路径] → 一级「聊天」只写 session 服务。loop 的 `/api/chat` 本 change 可不切；禁止两套新账本。
- [HOME vs 工作区] → session 元数据在 `$LOOP_HOME`；agent 的 cwd 仍是用户选的工作区，CLI `--workspace`/`-C` 不变。
- [pending 竞态] → 每 pending 一个 localId 写锁。

## Migration Plan

1. 新 Chat 只写 `$LOOP_HOME/sessions/`。
2. 一级「聊天」不读 loop `chat.jsonl`。循环详情若仍用旧路径，本 change 不强制 import。
3. 新 Chat 删除 fold / persistMainAsk。
4. Loop 编排与 loopaide CLI 本 change 不动。

## Verification tasks

一级 Chat 的「把活干完」用公开 coding 测试集抽样，不自造算法题。题面在 `src/test/resources/coding-tasks/tasks.json`：HumanEval/2、HumanEval/0（openai/human-eval）、Java/2、Java/0（HumanEval-X）。发给 agent 的是 `chat` 字段；`canonical_solution` 只给人看。Ask/阻塞 UI 仍用含糊一句，不占用这些题。

## Open Questions

- 无。v1 不展示未绑定 loop 的历史 loop 任务表。
