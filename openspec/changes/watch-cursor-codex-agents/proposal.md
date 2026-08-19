## Why

同时开多个 Cursor / Codex agent 时，缺少统一控制面：没有人负责定 goal、按 **正交工作流** 派活（多项目、前后端、代码/文档、独立阶段、不同成本的手）、盯进度、在某条流停住时写出 continue。需要本机 **主 agent + subagent** 架构：主 agent 只判断，subagent 干一条正交流（内部 multi-agent 是 CLI 自己的事），`loopaide` 做发现、状态和 CLI 拉起（不依赖 IDE）。

## What Changes

- 新增角色分离：选定的 **主 agent** 只做判断（改 goal、拆任务、给 stuck/failed 写 continue）；**不得**自己改业务代码。**daemon 做确定性活**：观察分类、loop 状态派生、有 prompt 的 pending 直接 kick、session 复用、非法 bind 拒绝。不是所有编排都进主 agent。
- 新增 **MainAgent 端口**：主 agent 可替换。**Cursor/Codex 当主 agent 是一等选项**（v1 即此）；AgentScope 是后来可并存的另一种实现。交互是 `turn`（plan/tick/chat → 监督结果），不是 `SubAgent` 的 spawn/PTY。定位：只编排，不改代码。
- 新增 **SubAgent 端口**：kick/resume/attach/观察/发现只走统一接口；v1 实现 Cursor 与 Codex，其它 kind 加 adapter 即可。
- 新增 **subagent** 任务执行：一条任务 = 一条正交流 = 一个 session。拆分轴：多项目、同项目完全正交（前后端、代码 vs 文档）、长流程里互不等待的独立阶段、按成本和职责选 `assignee`。会打架的活 MUST 交给同一个 subagent。禁止 bind 主 session。
- 新增编排循环：`plan` 让主 agent 拆任务，daemon 立刻 kick 已有 prompt 的 pending；`watch` 先跑确定性 pump，**只有** stuck/failed 需要判断时才 `tick` 主 agent。
- 新增本地 agent 发现：第一次 `plan`（或带 goal 启动）时扫描 PATH 上的 `agent`/`cursor-agent` 与 `codex`，选定主 agent kind。
- 新增观察层：只吃本 harness 拉起的 CLI JSON stream（Cursor `stream-json`，Codex `exec --json`），结合 pid/exit。不扫 `store.db` / Codex session 文件。
- 新增 **有状态 CLI**（Herdr 模型）：`loopaide` 连本机 daemon，落地先列出已有 loop；选中才复用该 loop 的 session。已有 daemon / 已有 `workerId` 则复用，不新开 session。关终端不等于停 agent。
- 新增本地 Web **操作台**：Loops + Overview（主对话、任务表、接手终端 = agent CLI、git 列表、**在 Cursor 打开** 看 diff/改文件）。不嵌 Monaco。不用 Cursor IDE Agent 当 worker。
- 状态落在 `~/.loopaide`。不读 IDE `agent-transcripts`，不改 `hooks.json`。

## Capabilities

### New Capabilities

- `loop-control-plane`: 多 loop、每 loop 独立主 agent 会话、任务/subagent、完成判定、状态持久化。
- `main-agent-port`: 可替换主 agent 交互接口（turn/plan/tick/chat）；与 SubAgent 分端口。
- `subagent-port`: 统一 subagent 交互接口与进程内 registry；可扩展接入其它 CLI。
- `local-agent-discovery`: 启动时发现本机 agent CLI，选定主 agent kind。
- `main-subagent-orchestration`: 主 agent 生成 loop、分配、盯进度、产出 continue；harness 执行。
- `worker-observation`: 从 CLI JSON stream 观察主 session 与 subagent 的 running/idle/stuck/done。
- `cli-web-surfaces`: 有状态 `loopaide` 客户端 + daemon 上的 Web 操作台。
- `cli-worker-launch`: 拉起/resume 主 agent 与 subagent，禁止任务占用主 session。

### Modified Capabilities

- （无既有 capability；本仓库为新建。）

## Impact

- **新建仓库代码**：Java 21 Maven CLI/API、Vite+React 操作台、主 agent 系统 prompt、JSON stream reader、JSON 状态。
- **本机路径**：读写 `~/.loopaide`；不读 Cursor/Codex 会话目录。
- **依赖**：JDK 21、Spring Boot 3.4+（daemon：Web/SSE/WS/DI）、picocli（CLI 客户端）、Pty4J、Node（仅构建前端）、本机 `agent`/`codex`；看文件用本机 `cursor` IDE；前端 React + xterm.js。不用 Spring Cloud / Data / Security。
- **非目标**：主 agent 直接写业务代码（harness 不得把任务 bind 到主 session）、v1 不内置 LLM 主 agent（后期再把 loop 做成 agent）、Cursor IDE、IDE hook、Cursor SDK、Automations、云端托管、Slack、自动代码评审。
