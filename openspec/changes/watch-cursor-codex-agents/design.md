## Context

仓库几乎是空的：只有 OpenSpec 脚手架。Worker 全部走终端 CLI，不经过 Cursor IDE：

- Cursor Agent CLI：`agent` / `cursor-agent`。headless 用 `-p --output-format stream-json`。`session_id` 来自 stream 的 `system.init`（与 `--resume=<chatId>` 同一套）。官方确认 IDE `agent-transcripts` 与 CLI chats **不是同一套 id**。
- Codex CLI：`codex exec --json`。`thread_id` 来自 stream 的 `thread.started`。续跑用 `codex exec resume`。

约束：本机、无账号、无云后端；JDK 21、`agent`、`codex` 已装。v1 不引入 Cursor SDK / Automations / IDE hook。

## Goals / Non-Goals

**Goals:**

- 用持久化状态管 **多个活动 loop**：每个 loop 自己的 goal、**自己的主 agent session**、subagent 任务。Agent 多 session 对应该模型：一 loop 一脑子，不是全局一个脑子。
- CLI 第一次需要 loop 时（`plan` / 带 goal 启动）发现本机 agent CLI，选定 **主 agent kind**（编排者，不是默认码农）。不要求单独 `init`。
- 主 agent 确认 goal、生成 loop、分配任务、盯进度、写出 subagent 的 continue prompt。
- subagent（独立 Cursor/Codex session）执行任务；harness 只负责拉起、resume、观察。
- 用 CLI `loopaide` 当 **有状态客户端**（Herdr 模型）：连本机 daemon，有旧 session 就复用；Web 操作台是同一 daemon 的另一个客户端。

**Non-Goals:**

- 依赖 Cursor IDE、Agents Window、`agent-transcripts`、用户级 `hooks.json`。
- 用 Cursor SDK `Agent.create` / `Agent.resume`（与 CLI chatId 不是同一套 store）。
- 扫描 `~/.cursor/chats/**/store.db` 或 `~/.codex/sessions/**/*.jsonl` 当进度源。
- 让主 agent 自己实现业务代码，或把任务 bind 到主 agent session。
- 自动评审代码质量。
- 多租户、远程看板、Slack/邮件通知。
- 做成 Herdr/tmux 那种任意分屏工作区编辑器；v1 不复制全套 pane 布局，不在 Web 里嵌 Monaco/LSP。
- 七段式 Operating Spec（F1–F7）、仓库内 `.loopaide/spec/`、跨 loop Queue、Runs/Logs/Spec/Settings 独立页、Pause loop。原型可作布局参考，这些不进 v1。
- 用 Cursor **IDE Agent / SDK / composer** 当 worker（chatId 不是一套）。允许用 `cursor` 二进制 **打开文件夹/文件** 当编辑器。

## Decisions

### D1. Java 21 + Spring Boot daemon，状态在 `~/.loopaide`

- **选择**：Maven 单模块。长期跑的是 **Spring Boot daemon**（Store + 确定性调度 + Workers + PTY + HTTP）。`bin/loopaide` 是 picocli 客户端：探测 `127.0.0.1:8787`（pid 见 `$LOOP_HOME/loopaide.pid`），没有就拉起 daemon 再连。fat jar 内嵌 `web/dist`。
- **理由**：daemon 就是本机 service server——DI、生命周期、REST/SSE/WebSocket、定时 pump、优雅停，用 Spring Boot。不是云上多租户，所以 **不要** Spring Cloud / Spring Data / Security（v1 只绑 localhost）。不用 Javalin 另造一套 HTTP。
- **运行时**：JDK 21，Spring Boot 3.4+。v1 不做 GraalVM native image。HTTP 只绑 `127.0.0.1`。
- **后端库**：Spring Web + WebSocket（daemon）、picocli + JDK HttpClient（CLI）、Jackson、Pty4J。业务包仍是 `store` / `orchestrator` / `workers`，Boot 只做装配和入口。
- **前端**：Vite + React + TypeScript + xterm；开发时代理到 daemon。看/改代码用本机 Cursor 打开 cwd，不在 Web 内嵌编辑器。
- **传输**：CLI 和浏览器走 **同一套** `http://127.0.0.1:8787`。不再单独搞 unix socket RPC。单实例靠 pid + 端口探测，禁止起第二个 daemon。

### D2. 启动时发现本地 agent 并选定主 agent

发现 = 遍历 `SubAgentRegistry` 的 `discover()`。v1 注册 `cursor`、`codex` 两个 adapter：

| kind | PATH 探测 | 解析出的二进制 |
| --- | --- | --- |
| `cursor` | `agent`，否则 `cursor-agent` | 命中的绝对路径 |
| `codex` | `codex` | 命中的绝对路径 |

`loopaide plan` / `loopaide agents` / 带 goal 的首次启动 / Web `GET /api/agents` 都走 registry。未注册的 PATH 二进制（如 `claude`）v1 **可在 agents 里标 unsupported**，不得当 `mainAgent` / `assignee`，直到有对应 `SubAgent`。

选定规则（按顺序，发生在**第一次创建 loop** 时，通常是 `plan "<goal>"`）：

1. 显式 `--main <kind>` 或 Web/CLI `main` 传入的 kind，且必须已发现且 `selectableAsMain`。
2. 只发现一种可选主 agent → 自动设为主 agent，中文打印「已自动选择 …」。
3. 发现多种且 stdin 是 TTY → 中文编号列表，读一行选择。
4. 发现多种且非 TTY（脚本）→ 失败，要求 `--main`。
5. 一种都没发现 → `plan` 失败，提示安装已注册 adapter 的 CLI。

不把「建空 loop」做成用户必须先跑的 `init`。`plan "<goal>"` 在没有 loop 时 MUST 一并：发现 → 选主 agent → 写入该 loop → 拉起**该 loop 自己的**主 session。已有 loop 时，普通 `plan` 续跑 **current** loop 的主 session。`plan --new "<goal>"` MUST 再开一个 loop、再开一条新的主 session，**不得**停掉或归档旧 loop。`loopaide use <loop-id>` 切换 current。归档用显式 `archive`，不是 `--new`。

裸命令 `loopaide "<goal>"` MUST 等价于 `loopaide plan "<goal>"`。

主 agent 写入 `loop.mainAgent`（kind）和 `loop.mainAgentBin`（解析路径）。主 agent **不是**任务默认执行者。`loop.defaultSubAgent` 默认为已发现的另一种 kind；若只发现一种，则默认仍用该 kind，但每次任务 kick 必须开 **新 session**，不得 resume `loop.mainWorkerId`。`loopaide main <kind>` 只换编排者 kind；若主 session 已存在则下次 `plan`/`tick` 用新 kind 开新主 session，旧主 session 不再使用。

### D2.1 主 agent 编排，subagent 执行

角色：

| 角色 | 谁 | 职责 |
| --- | --- | --- |
| 主 agent | **每个 loop 一条**独立 CLI session（该 loop 的 `mainWorkerId`） | **只做判断**：确认/改写 goal；生成或增补 tasks；给 stuck/failed 写 continue。禁止改业务代码。禁止回答「进程还在不在」这类已有确定答案的问题。不得和其他 loop 共用同一 `mainWorkerId`。 |
| subagent | 每条任务独立的 cursor chat 或 codex session | 只执行被分配的任务 prompt / continue prompt。 |
| daemon / harness | 本仓库 Java 运行时（`orchestrator` 包是胶水，不是脑子） | **确定性活**：发现 CLI、存状态、session 复用、观察分类、loop 状态派生、pending+prompt 直接 kick、落地监督 JSON、拒绝非法 bind。不 invent 任务、不编 continue 文案。 |

主 agent 每次 `plan`/`tick` 也走 JSON stream。harness 等到终端 `result` 事件后，从 `result` 字段解析监督 JSON（整段可 `JSON.parse` 则用之，否则取最后一个 ` ```json ` 围栏）。v1 schema：

```json
{
  "goal": "确认后的一句话目标",
  "tasks": [
    { "id": "t1", "title": "...", "assignee": "cursor", "prompt": "...", "dependsOn": [] },
    { "id": "t2", "title": "...", "assignee": "codex", "prompt": "...", "dependsOn": [] },
    { "id": "t3", "title": "...", "assignee": "cursor", "prompt": "...", "dependsOn": ["t1", "t2"] }
  ],
  "continues": [
    { "taskId": "t1", "prompt": "上一次停在测试失败，继续修并跑测试" }
  ],
  "notes": "可选，给人看的短说明"
}
```

- `plan`：主 session 若不存在则按 D3 拉起；prompt 为系统说明 + 用户原始 goal；应用返回的 `goal` 与 `tasks`（空 continues）。落地后 daemon **立刻**对有 prompt 的 pending kick，不必再等一次 tick。
- `tick`：用户显式调用，或 watch 判定 **需要判断** 时才走。把当前 loop 状态喂给主 agent；应用新 tasks（只增不删已有 id）和 `continues`（仅对 stuck/failed 且已 bind）。`loop.mainControl=human` 时 MUST 拒绝 tick/plan/chat。
- `watch`：对每个非归档 loop 跑 **确定性 pump**（观察、rollup、dispatch pending）。**不得**对一切正常 running 的 loop 去 resume 主 session。仅当该 loop `needsJudgment`（见 D2.3）时才 tick 主 agent。`mainControl=human` 的 loop 跳过 tick，仍跑观察。`control=human` 的任务 MUST 跳过 kick/continue。
- `plan --new`：新 loop + 新主 session；旧 loop 继续跑。
- `continue <task-id> [text]`：人工指定 continue 文本，不经过主 agent（逃生口）。任务若在接管中 MUST 拒绝。
- Web 主 agent 页：对话 + 终端。对话走 stream-json；终端接管同一 `mainWorkerId` 的交互式 CLI。两者不能同时占用该 session。
- Web 接管子 agent：把选中任务接到 subagent 终端（PTY）。主 agent 终端与一个 subagent 终端可同时存在。
- 主 agent 返回的 `assignee` 若指向未发现的 kind → 该任务不 kick，记 `failed` 原因。
- 主 agent JSON 缺字段则本轮 tick 失败，不改任务（fail open 到 blocked 需主 agent 重跑）。

系统 prompt 放 `src/main/resources/prompts/main.txt`，明确「你是主 agent，只做判断；有 prompt 的 pending 由 harness 自己 kick；不要实现任务；用 JSON 指挥 harness」。

### D2.3 daemon 做确定性活；主 agent 只在需要判断时上场

Java 包名 `orchestrator` 指的是 **确定性调度**，不是 LLM。主 agent 不是状态机。

**daemon 必须自己做（禁止问主 agent）：**

| 活 | 规则 |
| --- | --- |
| 观察分类 | `parseLine` + pid/exit + `LOOP_STUCK_MS` → running/done/failed/stuck/idle |
| loop 状态 | 全 done → done；有 failed/stuck → blocked；否则 running |
| dispatch pending | 任务 **ready**：`pending` + 非空 prompt + 已发现 assignee + `control=harness` + 不是 `mainWorkerId` + `dependsOn` 全部 `done`。所有 ready 任务 **并行 spawn**（各开自己的 session），直到打到 `loop.maxRunning`（默认 4，`LOOP_MAX_RUNNING` 可改）。超出的继续 pending，不叫主 agent。 |
| session 复用 | 活 PTY → attach；否则 resume Store 里的 id；否则才新建 |
| 落地监督 JSON | upsert tasks（只增不删 id）；合法 continues 才 resume；缺字段本轮不改任务 |
| 拒绝 | bind `mainWorkerId`、未知 kind、`control=human` 时 kick/continue |
| 用户终态 | `done`/`fail` 标记后观察层不得改回 |
| 打开编辑器 / git | `cursor` / `git diff`，不经主 agent |

**`needsJudgment`（这时才 `MainAgent.turn(tick)`）：**

- 至少一个任务是观察层给出的 `stuck` 或 `failed`（不是用户手动 `done`/`fail`），且 `control=harness`
- 或任务列表为空但 loop 仍 `running` 且距离上次 plan 已有过一轮（主 agent 没拆出活）——v1 仅显式 `tick`/`plan` 处理，watch 不为此反复打主 agent

**不需要判断（watch 不准 tick 主 agent）：**

- 全部任务 `running` 且未超时
- 有 pending 但已有 prompt 且未 ready（缺依赖或已满 maxRunning）（daemon 自己排队）
- 有 ready pending（daemon 自己并行 kick）
- 全部 `done`（loop 已派生 done）
- 用户已手动 `done`/`fail` 的任务（sticky，等用户或显式 `tick`/`plan`）

显式 `loopaide tick` / `plan` / `chat` 仍是用户要判断，必须打主 agent。`loopaide continue` 仍不打主 agent。

主 agent 的 `continues[]` **只用于**已 bind 且 stuck/failed 需要新指令的任务。不要给「还没 kick 的 pending」写 continue——那是 daemon 的活。

**子 agent 状态如何进主 agent：** 没有直连、没有订阅。路径是：

```
subagent stdout JSON
        │
        ▼
 daemon reader.parseLine → 写 Store（status / lastEvent / updatedAt）
        │
        ├─ running / pending kick / 全 done  → 到此为止，不叫醒主 agent
        │
        └─ 状态边沿进入 stuck 或观察层 failed
                │
                ▼
         MainAgent.turn(tick, snapshot)
```

`tick` 的 snapshot 是 **合并后的任务表**，不是原始 stream 每一行。至少包含：goal、loopStatus、每条任务的 id/title/status/assignee/workerId/control/dependsOn/lastEvent/updatedAt。主 agent 凭这张表写 continues 或增补 tasks。`tool_call.started` 只更新 Store 给人和 Web 看，**不得**因此 resume 主 session。

显式 `loopaide tick` 把同一张快照再喂一次，即使当前没有 stuck。

### D2.4 子 agent 的粒度是正交工作流，不是工单切片

子 agent 解决的是 **互不抢同一份工作树的独立流**，外加 **按成本和职责选不同的手**。不是把一个实现拆成很多工人。

**应该拆成多条 harness 任务（可并行）的情况：**

| 轴 | 例子 |
| --- | --- |
| 多项目 / 多 `cwd` | 仓库 A 和仓库 B |
| 同项目里完全正交 | 前后端分离；写代码 vs 写文档；互不改同一批文件的模块 |
| 长流程里的独立阶段 | 能同时开工、互不等待、不共享未提交状态的事 |
| 成本 / 负责程度 | 核心实现交给更贵、更强的 kind；文档、样板、低风险活交给更便宜的 kind |

一条任务 = **一个正交流** = 一个 subagent session。那个 CLI 内部要不要再开 multi-agent，loopaide **不管**。

**不要拆：** 会改同一批文件、共享未提交状态、后一步必须吃前一步 diff 的活。那种合成 **一条** prompt，交给 **一个** subagent。不要靠 `dependsOn` 给同一冲突域排队——那种不该是两条 harness 任务。

`dependsOn` 只表达 **跨流先后**（先发库、再改依赖它的另一个项目）。`assignee` 是选哪只手（v1：`cursor` / `codex`），主 agent MUST 按职责和成本选，不要默认所有任务同一 kind。

并发上限仍适用（每 loop `maxRunning` 默认 4，全局 `LOOP_MAX_RUNNING` 默认 8）。并行是正交流的结果，不是目标。UI 仍 1 主 + 1 子焦点终端。

系统 prompt MUST 写：正交才拆；冲突合成一条；贵的活、轻的活分给不同 assignee；内部 multi-agent 不管。

### D2.2 主 agent 也是可替换端口，交互接口与 SubAgent 分开

两边都能换实现，**定位不同，所以接口不同**：

```
plan / tick / chat                    kick / continue / 接手
        │                                      │
        ▼                                      ▼
 MainAgentRegistry.get(mainKind)     SubAgentRegistry.get(assignee)
        │                                      │
        ▼                                      ▼
 turn(...) → SupervisorTurn           spawn / resume / attachPty / parseLine
        │                                      │
        └────────  continues[]  ───────────────┘
```

```java
public interface MainAgent {
  String kind();                 // cli-cursor | cli-codex | agentscope
  Optional<Discovered> discover();
  boolean supportsPty();
  SupervisorTurn turn(TurnRequest req);  // plan | tick | chat
  // chat 可再提供 token 流；cli 实现用 SubAgent 只当传输
}
```

`TurnRequest`：goal、任务快照、可选用户一句话、mode。`SupervisorTurn`：仍是 D2.1 的 goal/tasks/continues/notes + assistantText。Harness 负责落 Store、按 continues 调 SubAgent。主 agent **没有** spawn/attachPty 义务。

v1：`CliCursorMainAgent` / `CliCodexMainAgent` 内部调用对应 `SubAgent` 拉起 session、解析 JSON——那是传输，不是「主 agent 也是 subagent」。后期：`AgentScopeMainAgent` 只实现 `turn`，不进 `SubAgentRegistry`。

### D3. SubAgent 端口：kick / resume / attach / 观察都走 adapter

Orchestrator **不**对 `cursor`/`codex` 写 if-else。任务 `assignee` 走 `SubAgentRegistry`。主 agent 走 `MainAgentRegistry`，不要把主 agent kind 当成又一个 subagent。接入新 coding CLI = 实现 `SubAgent` 并注册。

```
kick / continue / attach / parse stream
        │
        ▼
 SubAgentRegistry.get(kind)
        │
        ├─ spawn / resume     → print-mode 进程 + JSON stdout
        ├─ attachPty          → daemon PTY argv
        └─ parseLine          → bind id / lastEvent / done|failed
```

```java
public interface SubAgent {
  String kind();
  Optional<Discovered> discover();
  boolean selectableAsMain();
  boolean selectableAsSub();
  SpawnSpec spawn(SpawnRequest req);
  SpawnSpec resume(ResumeRequest req);
  PtySpec attachPty(AttachRequest req);
  Optional<StreamEvent> parseLine(String line);
  String formatWorkerId(String nativeSessionId);
  Optional<String> parseNativeId(String workerId);
}
```

`workerId` = `<kind>:<nativeSessionId>`。同一 kind 的主 session 也走这个 adapter，但任务禁止 resume `loop.mainWorkerId`。

v1 实现：`CursorSubAgent`、`CodexSubAgent`（下面两条 CLI 契约）。不加载外部 jar。未知 kind 中文失败并列出已注册 kind。

**主 agent 首次**（`plan`）：`registry.get(mainAgent).spawn`，从 `parseLine` 拿到 id 写入 `loop.mainWorkerId`。必须等到 adapter 给出终端成功事件才能解析监督 JSON。
**主 agent 续跑**（`tick`）：`resume(mainWorkerId)`。
**Cursor subagent 首次**：

  ```bash
  agent -p --trust --workspace <cwd> --output-format stream-json -- "<prompt>"
  ```

  从第一条 `system.init.session_id` bind `cursor:<session_id>` 后，kick 即可返回；reader 继续把后续事件写入状态。不调用 `create-chat`。v1 不加 `--stream-partial-output`。
- **Cursor 续跑**：任务已有 `workerId=cursor:<chatId>` 时加 `--resume=<chatId>`，仍用 `stream-json`。
- **Codex 首次**：`codex exec --json -C <cwd> --skip-git-repo-check -- "<prompt>"`。从 `thread.started.thread_id` bind。
- **Codex 续跑**：已 bind 时用 `codex exec resume <session_id> --json -- "<prompt>"`（若本机 CLI 不支持对该 id resume，则中文报错，不另开新 session）。
- **理由**：进度以 CLI 自己的 JSON stream 为准，不猜磁盘上的 session 文件。
- **备选**：扫 `store.db` / Codex jsonl — 用户明确不要。Cursor SDK — 另一套 store，v1 不用。

### D4. Cursor 可观察信号

只解析本 harness 拉起的 stdout：reader 把每一行交给该 worker 的 `SubAgent.parseLine`。不打开 `store.db`。

`CursorSubAgent` 字段：

| 字段 | 来源 |
| --- | --- |
| `id` | `cursor:<session_id>`，取 `type=system, subtype=init` 的 `session_id` |
| `title` | 已 bind 则用任务 title |
| `updatedAt` | 最近一条成功解析的 stream 事件时间 |
| `lastEvent` | 最近事件的 `type`（及 `subtype`，如 `tool_call.started`） |
| `pid` / `exitCode` | harness reader / CLI 子进程 |

分类：

- pid 仍在且尚未收到 `type=result` → `running`
- `type=result` 且 `subtype=success` 且 `is_error=false` → `done`
- 进程非 0 退出，或 `is_error=true` → 失败信号；任务非终态则 `failed`
- 已绑定、超过 `LOOP_STUCK_MS`（默认 5 分钟）无新事件 → `stuck`
- 进程 0 退出但没有 `result` → `idle`

harness 必须有 reader 吃 stdout；不能只 detached 把输出丢进文件再回头扫。原始行追加 `$LOOP_HOME/logs/<id>.ndjson`，状态以解析后的字段为准。

**禁止**扫描 `~/.cursor/chats`、`~/.cursor/projects/*/agent-transcripts`。v1 不加 `--stream-partial-output`。

### D5. Codex 可观察信号

只解析本 harness 拉起的 `codex exec --json` stdout（JSONL）。不读 `~/.codex/sessions`。

| 字段 | 来源 |
| --- | --- |
| `id` | `codex:<thread_id>`，取 `thread.started` |
| `title` | 已 bind 则用任务 title |
| `cwd` | 任务 `cwd`（kick 时传入 `-C`） |
| `updatedAt` | 最近一条成功解析的 stream 事件时间 |
| `lastEvent` | 最近事件的 `type`（如 `item.started`、`turn.completed`） |

分类：

- `turn.completed` → `done`
- `turn.failed` 或顶层 `error` → 失败信号
- pid 仍在且无终端事件 → `running`
- 已绑定且 5 分钟无新事件 → `stuck`

未知 `type` 忽略。不把磁盘上的 `task_complete` / `history.jsonl` 当主键。

### D6. 任务状态 = 声明状态 ⊕ 观察状态

任务自身有 `pending | running | stuck | done | failed`，以及 `control: harness | human`（默认 `harness`）。合并规则：

1. 用户标记 `done` / `failed` 为终态，观察层不得改回。
2. `control=human` 时：观察层保持 `running`（人工接管中），`tick`/`kick`/`continue` MUST 跳过该任务。
3. 未终态、`control=harness` 且已 `bind` worker：采用该 worker 的分类。
4. 未绑定 → `pending`。
5. loop `status=done` 当且仅当每个任务都是 `done`。任一 `failed`/`stuck` → loop `blocked`。否则 `running`。

卡住阈值默认 5 分钟，`LOOP_STUCK_MS` 可改。

### D7. 绑定：Cursor 必须是 CLI chatId

- `loopaide assign <task-id> <kind>` 只写已注册的 subagent kind，MUST NOT 写成「主 agent 自己干」。
- `loopaide bind` 若 workerId 等于 `loop.mainWorkerId` MUST 拒绝。
- Cursor 任务 kick 在 stream `system.init` 后 bind **新** `session_id`。
- Codex kick 在 `thread.started` 后 bind `thread_id`，MUST NOT bind 到 `mainWorkerId`。

### D8. 有状态 CLI：客户端连 daemon，旧 session 复用

模型跟 Herdr 一样：**daemon 拥有进程和 PTY；CLI 只是连上去。** 不是每次 `loopaide` 起一个新 JVM 去 fork 新的 `agent`。

```
loopaide / 浏览器
        │  HTTP 127.0.0.1:8787
        ▼
     Spring Boot daemon（唯一运行时）
        ├─ Store
        ├─ LoopPump（确定性调度；需要判断才调 MainAgent）
        ├─ 每 loop 一条主 session PTY（已有则 --resume）
        └─ 每任务一条 sub PTY
```

启动：

1. `loopaide`（TTY、无子命令）→ 探测 `127.0.0.1:8787`（失效则起 Boot daemon），**落地是 loop 列表**（id / goal / status / 主 agent / PTY 是否活着 / current 标记）。不自动 attach PTY。选中一行才 `use` 并复用该 loop 的主 session。从 PTY detach 回到列表。空则提示 `plan "<goal>"`，不建 loop。
2. `loopaide ls` → 同一份列表打到 stdout 后退出。`loopaide <loop-id>` → `use` + attach 该主 session。
3. `loopaide <subcommand>` → 打同一套 `/api/*`，打完结果就退出，**不**再起一套 worker。
4. `loopaide stop` 才停 daemon。关终端 / Ctrl+D detach，agent 继续跑。
5. HTTP 跟着 Boot 起，不必单独 `serve` 才能用 Web；`serve` 若保留则只是「确保 daemon 在听」。

复用顺序（主 session 与任务相同）：

1. daemon 内存里该 `workerId` 的 PTY 还在 → attach 这条，禁止再 spawn。
2. PTY 没了但 Store 有 `mainWorkerId` / `task.workerId` → `--resume` / `exec resume` **同一 id**。
3. 都没有 → 才新建 session。

`plan --new` 才新开 loop + 新主 session。普通 `plan` / 再连 CLI **不得**给 current loop 再开一条主 session。

裸 `loopaide "某句话"` 仍等于向 daemon `plan` 那句话。`--help` 打印中文用法。

子命令仍是：`plan` `tick` `continue` `agents` `main` `add` `assign` `bind` `done` `fail` `kick` `status` `ls` `diff` `open` `watch` `use` `archive` `stop` `attach`。`open` 用 Cursor IDE 打开任务 cwd/文件。

Web 仍是同一 daemon 的 UI。xterm / CLI attach 接 **同一条** daemon PTY。布局跟操作台原型走，**只落 MVP 两页**：

```
┌──────────────────────────────────────────────────────────┐
│ loopaide                                                    │
├──────────┬───────────────────────────────────────────────┤
│ Loops    │ 主对话 / 任务表 / git 改动列表                  │
│ Overview │ 接手 → 本页 xterm = 当前 agent CLI             │
│ Agents   │ 「在 Cursor 打开」→ 本机 Cursor 看 diff / 改文件│
└──────────┴───────────────────────────────────────────────┘
         另开窗口: Cursor IDE（编辑器 + Git）
```

- **Loops**：goal 卡片。`+ New loop` → `plan --new`。
- **Overview**：主对话 + 任务表 + git 文件列表。**接手** = 本页 xterm 接到当前 coding agent CLI。**在 Cursor 打开** = `cursor <cwd>` 或 `cursor -g file:line`，用 Cursor 的编辑器和 Git 看 Codex/Cursor CLI 写下的 diff。不要 F1–F7、不要 Web 内 Monaco。
- **侧栏 Agents**：主 session + 已 bind 任务。
- v1 **不能**把进程塞进 Cursor 集成终端（那要扩展）。Agent 说话在 loopaide 接手终端；编辑在 Cursor 窗口。也可把同一 `--resume=<id>` 自己贴到 Cursor 终端里。

实时通道：SSE 对话；`/ws/pty?target=main`；`/ws/pty?taskId=`。HTTP 写操作与 CLI RPC 同一套命令。

### D9. 人接手 = 连上当前这条 coding agent

任务上的 **接手** 是把操作员接到 **该任务已 bind 的 coding agent**（Cursor/Codex 同一 `workerId`），在它的交互式 CLI 里自己 prompt、让它改代码。不是新开 agent，不是发给主 agent，不是打开 IDE。

```
人手接
   → 停 print-mode reader（若有）
   → attachPty resume 同一 native id
   → xterm / 本机 TTY = 这条 agent
   → 人输入 prompt；agent 用自己的工具改 cwd
   → git 改动面板跟着工作区变
   → detach：session 仍在，control 回到 harness
```

**复用：** daemon 里已有该 worker 的 PTY → 只接上。否则 `--resume` / `exec resume` 同一 id。没有 id 才按 D3 先 kick 出 id 再 attach。接手后 `control=human`，`tick`/`kick`/`continue` 跳过该任务——人正在跟它说话。

**Detach：** 关终端 / Ctrl+D / 关 WebSocket MUST NOT 杀 PTY 或 agent。`loopaide stop` 或显式关 pane 才结束进程。

**主 vs 子：** 不得把 `mainWorkerId` bind 成任务。主 PTY 接手只编排，不在那里改业务代码。同时最多 1 条焦点主 PTY 视图 + 1 条子 PTY 视图；后台 PTY 可以更多。

### D10. 无 IDE hook

v1 不安装、不读取 `~/.cursor/hooks.json`。进度只来自本 supervisor 拉起的 CLI JSON stream 与子进程 pid/exit。

### D11. 默认不绕过审批

- Cursor kick **必须**带 `--trust`（headless 需要），**必须**带 `-p`。
- 接管 PTY 中的交互式 Cursor **不得**带 `-p`（需要真正终端）。
- Cursor kick **不得**默认加 `--force` / `--yolo`。
- Codex kick **不得**默认加 `--dangerously-bypass-approvals-and-sandbox`。
- 需要无人值守全自动时，由用户显式传 documented flag。

每个 CLI 子进程由 harness reader 接管 stdout（NDJSON），stderr 与原始行追加 `$LOOP_HOME/logs/<id>.ndjson`，pid 写入任务。kick 在拿到 session id 后即可返回，reader 继续跑到进程结束。`agent` / `codex` 不在 PATH 时中文失败，不假成功。

### D12. 主 agent 是可替换端口；Cursor/Codex 当主是一等选项

Harness **不是**主 agent。它跑确定性 pump，只在 `needsJudgment` 或用户显式 `plan`/`tick`/`chat` 时才问主 agent。

```
watch / 观察事件
        │
        ▼
  daemon pump（分类、rollup、kick pending）
        │
        ├─ 不需要判断 → 结束
        │
        └─ needsJudgment 或用户 plan/tick/chat
                │
                ▼
         MainAgent.turn(...)
                │
                ▼
         落地 Store + 合法 continues 才 resume
```

- **v1 且长期有效**：`CliCursorMainAgent` / `CliCodexMainAgent` — PATH 上的 `agent` / `codex` 当主 agent 完全合法。内部用对应 `SubAgent` 当传输，解析 D2.1 schema。同一 loop 里任务仍须另开 session，不得 bind `mainWorkerId`。
- **额外实现**（本 change 不写）：`AgentScopeMainAgent`。与 CLI 主 agent **并存**，按 loop 选 `mainKind`，不是取代 Cursor/Codex 主 agent。AgentScope 不要做成 SubAgent；也不要用它自带的 sub-agent 去拉 Cursor。
- 接入时只加 `MainAgent` 实现并注册。**不要改** `Store`、`SubAgent`、kick/continue/接手。
- AgentScope 主 agent **禁止**挂 Bash/Read/Write/Edit 这类改业务代码的 tool。只挂编排 tool（或仍输出 D2.1 JSON）：看 snapshot、upsert tasks、对已 bind worker `continue`。写代码继续走 `SubAgentRegistry`。
- `mainWorkerId` 只属于 `cli-*`；`agentscope` 没有外部 CLI session，Web 主页以对话为主，不必主 PTY。
- 每 loop 仍是自己的 AgentScope 会话/memory，不要全局一个脑子。

v1 不接模型 API、不把 AgentScope 打进本 change。Java 包分开：`orchestrator`（确定性调度 + 调用 MainAgent）、`workers`、`store`、`daemon`、`cli`。

### D13. 存储：接口 + v1 文件实现

Orchestrator、Workers、CLI、Serve **只依赖 `Store` 接口**，不直接读写路径。后续换 SQLite / 别的实现时，不改那四层。

```
Store
  listLoops() / get(id) / put(loop) / create(goal, main…) / archive(id)
  currentId() / use(id)
  appendChat(loopId, message) / readChat(loopId)
  appendLog(loopId, workerKey, ndjsonLine)
```

- `put` 必须原子：并发 `add` 不得丢任务或写坏文档。
- chat / log 是只追加；实现可以是 jsonl，也可以是表。
- 不把 PTY 缓冲、密钥、Cursor/Codex 磁盘 session 放进 Store。

**v1 实现 `FileStore`**（默认 `$LOOP_HOME`，`LOOP_HOME` 可覆盖）：

```
$LOOP_HOME/
  index.json
  index.lock
  loopaide.pid               # 活进程 + :8787 可连则复用，不另起 daemon
  loops/<loopId>/
    state.json
    chat.jsonl
    logs/{main,t1}.ndjson
  archive/<utc>-<loopId>/
```

`index.json`：`{ "version": 1, "currentLoopId": "…", "loopIds": ["…"] }`

每个 loop 的 `state.json` 形状：

```json
{
  "id": "…",
  "goal": "…",
  "createdAt": "…",
  "status": "running",
  "mainKind": "cli-cursor",
  "mainAgent": "cursor",
  "mainAgentBin": "/usr/local/bin/agent",
  "mainWorkerId": "cursor:…",
  "mainControl": "harness",
  "defaultSubAgent": "codex",
  "maxRunning": 4,
  "notes": "",
  "tasks": []
}
```

v1 规则：`put` = 文件锁 + temp/rename；多 loop 多 `mainWorkerId`；`plan --new` 不归档；pid 只是提示。v1 **不写** SQLite。换存储时另做一个 `Store` 实现并改装配，不改 schema 语义。

### D14. 编辑用 Cursor 打开；agent CLI 在接手终端

Codex 没有编辑器。看 diff / 手改 **统一打开 Cursor IDE**（`cursor` 二进制），不要在 loopaide Web 里嵌 Monaco，也不要用 Cursor 的 **Agent 面板**（那套 id 和 CLI `chatId` 不是一个 store）。

```
接手          → loopaide xterm：当前 worker 的 agent / codex CLI（同一 workerId）
在 Cursor 打开 → cursor <task.cwd>  或  cursor -g <file>:<line>
git 列表       → GET /api/changes 仍列出改动；点文件优先打开 Cursor
loopaide diff t1  → 终端打印 unified diff
```

`kick` 仍然只许 `agent`/`cursor-agent`/`codex`，**禁止**用 `cursor` IDE 当 worker。打开编辑器是另一条命令，不拉起 IDE Agent。

任务 `assignee=codex` 时同样 `cursor <cwd>`：工作区是同一份 git，Cursor 只当编辑器。Codex 会话仍在 loopaide 接手终端（`codex exec resume` 同一 `thread_id`）。不要在 Cursor Agent 面板里接着聊，那不是这条 CLI session。

PATH 上没有 `cursor` 则中文提示安装 Cursor；git 列表和 `loopaide diff` 仍可用。不读 `~/.codex/sessions`。v1 不做 Cursor 扩展，所以 agent CLI 默认不在 Cursor 集成终端里。

## Risks / Trade-offs

- [主 agent 把实现活自己干了] → 系统 prompt 禁止；harness 拒绝把任务 bind 到 `mainWorkerId`。
- [把同一冲突域拆成多条 harness 任务] → 系统 prompt 禁止；打架的活合成一条；正交才拆；内部 multi-agent 交给 Cursor/Codex。
- [主 agent JSON 解析失败] → 本轮 tick 不改任务，status 记 notes，loop 保持 running/blocked 由已有任务状态决定。
- [非 TTY 脚本无法选主 agent] → 必须传 `--main`；只发现一种则自动选。
- [`agent ls` 是 TUI，不适合脚本] → 不扫磁盘；id 来自 `stream-json` 的 `system.init.session_id`。
- [看不到未托管的本机 agent] → 故意的；v1 只盯 loopaide 拉起的 session。
- [把 IDE composer id 误当成 chatId] → `--resume` 失败即标记 failed 并提示。
- [未加 `--force` 的 `agent -p` 可能停在命令确认] → 文档写明；v1 不默认 yolo。
- [接管与 print-mode 抢同一 session] → 接管前停掉 stream reader；`control=human` / `mainControl=human` 期间对应 resume 跳过。
- [主 agent 终端里无法解析监督 JSON] → 终端占用期间禁用 chat/plan/tick；放回后再走 stream-json。

## Migration Plan

- 新项目，无线上数据。首次 `loopaide plan "<goal>"` 创建 `~/.loopaide` 并拉起主 agent。
- 回滚：`loopaide stop`，删除本仓库代码；`~/.loopaide` 可整目录删除。
- 不迁移 IDE transcript，不扫描既有 CLI session 文件，不修改用户 `hooks.json`。

## Open Questions

- 无人值守是否要把 `--force` / Codex bypass 做成 loop 级默认（v1 默认关）。
- 后期 loop 内置主 agent 时，监督 JSON schema 是否要加 `status`/`completes`（v1 先保持现 schema）。
