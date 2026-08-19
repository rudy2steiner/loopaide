# 实现任务（按正交流；Wave 0 之后可多 agent 并行）

包根：`com.loopaide`。各流 **只改自己的目录**，契约在 Wave 0 一次定死。

依赖：`0` → `A|B|C|D|E` 并行 → `F`。

## 0. 契约（必须先完成，一个 agent）

目录：仓库根、`src/main/java/com/loopaide/{store,workers,orchestrator}` 的 **接口与模型**、`src/main/resources/`。

- [x] 0.1 Maven 单模块：Java 21 + Spring Boot 3.4，artifact `loopaide`，Boot fat jar 可含 `web/dist`；`bin/loopaide` 默认 picocli 客户端，探测不到 `127.0.0.1:8787` 再拉起 daemon
- [x] 0.2 `.gitignore`：`target/`、`web/node_modules/`、`web/dist/`、`.idea/`、误放的 `.loop/` / `.loopaide/`
- [x] 0.3 `src/main/resources/prompts/main.txt`：只判断；正交才拆；按成本选 assignee；会打架的合成一条；禁止实现任务
- [x] 0.4 包骨架：`store` / `orchestrator` / `workers` / `daemon` / `cli`；模型与接口落在 store+workers+orchestrator，**实现类留给各流**
- [x] 0.5 `Store` 接口 + `FileStore`；`Loop`/`Task` 模型含 `dependsOn`、`maxRunning`、`mainWorkerId`、`control`
- [x] 0.6 `SubAgent` / `MainAgent` 接口 + 两个 Registry（可先空实现列表）；未知 kind 中文失败的契约写在 registry
- [x] 0.7 JUnit：FileStore 原子 put、禁止路径泄漏到接口

## A. workers（正交流：CLI adapter）

目录：**仅** `src/main/java/com/loopaide/workers/` 与对应 test。禁止改 daemon/cli/web。

- [x] A.1 `CursorSubAgent`：discover `agent`/`cursor-agent`；spawn/resume/attachPty；`parseLine`（`system.init` bind、`result` success → done）；默认 `-p --trust`，无 `--force`/`--yolo`；不得 `create-chat`
- [x] A.2 `CodexSubAgent`：discover `codex`；`exec --json` / `exec resume`；`parseLine`（`thread.started` bind、`turn.completed` → done）；无 sandbox bypass
- [x] A.3 `StreamReader`：逐行 `parseLine`；未知 type 忽略；`Store.appendLog`；不读 `store.db` / transcripts / Codex sessions
- [x] A.4 `CliCursorMainAgent` / `CliCodexMainAgent`：只当 MainAgent，内部用对应 SubAgent 当传输
- [x] A.5 注册进 Registry；`selectableAsMain` / `selectableAsSub`；JUnit parseLine 与未知 kind

## B. orchestrator（正交流：确定性调度）

目录：**仅** `src/main/java/com/loopaide/orchestrator/` 与对应 test。只依赖 Store + Registry 接口。**禁止** 出现 `"cursor"` / `"codex"` 字符串。

- [x] B.1 `plan`：无 loop 则建；`--new` 另开；current 续跑同一 `mainWorkerId`；两 loop 不共用主 session
- [x] B.2 任务 `add`/`assign`/`bind`/`done`/`fail`/`main`；禁止 bind `mainWorkerId`；`status` 派生
- [x] B.3 落地 `SupervisorTurn`：upsert tasks（只增不删 id）；解析失败不改任务
- [x] B.4 ready 定义：pending + prompt + dependsOn 全 done + 未超 maxRunning；正交任务并行 kick；冲突域不在这里拆
- [x] B.5 `tick` / `watch`：pump 观察+rollup+kick ready；仅 `needsJudgment`（stuck/观察层 failed）才 `MainAgent.turn`；`continue` 不经主 agent
- [x] B.6 `control=human` 跳过 kick/continue；`mainControl=human` 拒绝 plan/tick/chat
- [x] B.7 JUnit：并行 kick、dependsOn 等待、超 maxRunning 排队、禁止 bind 主 session、grep 无 kind 字符串

## C. daemon（正交流：Spring Boot HTTP/PTY）

目录：**仅** `src/main/java/com/loopaide/daemon/`、`src/main/resources/application.yml`。调用 orchestrator 接口。

- [x] C.1 Boot 绑 `127.0.0.1:8787`；写 `$LOOP_HOME/loopaide.pid`；静态托管 `web/dist`（可暂缺）
- [x] C.2 `GET /api/state`、`GET /api/agents`、`GET /api/changes`
- [x] C.3 POST `/api/plan|tick|continue|main|add|assign|bind|done|fail|kick|chat|attach|detach|use|archive|open`；校验失败中文 4xx
- [x] C.4 SSE 主对话；`/ws/pty?target=main` 与 `?taskId=`；Pty4J；断开不杀 PTY
- [x] C.5 `open`：`cursor <cwd>` / `-g file`；禁止当 worker
- [x] C.6 session 复用：活 PTY → attach；否则 resume Store id

## D. cli（正交流：picocli 客户端）

目录：**仅** `src/main/java/com/loopaide/cli/`、`bin/loopaide`。只打 HTTP，不 fork agent。

- [x] D.1 探测 `:8787`，没有则拉起 daemon；`stop` 才杀
- [x] D.2 无子命令 + TTY → loop 列表，不自动 attach PTY；`loopaide <loop-id>` 才 use+attach
- [x] D.3 子命令：`plan`/`tick`/`continue`/`agents`/`main`/`add`/`assign`/`bind`/`done`/`fail`/`kick`/`status`/`ls`/`diff`/`open`/`watch`/`use`/`archive`/`attach`/`stop`；裸 goal = plan
- [x] D.4 `plan` 引导：`--main` → 唯一自动选 → TTY 编号 → 非 TTY 失败
- [x] D.5 中文 `--help`；未知命令非 0

## E. web（正交流：前端）

目录：**仅** `web/`。API 以 C 的路径为准，开发期可 mock。

- [x] E.1 Vite + React + TS；proxy `:8787`
- [x] E.2 Loops 卡片 + Overview：主对话、任务表、接手 xterm、git 列表、「在 Cursor 打开」
- [x] E.3 不做 F1–F7、Queue、Monaco
- [x] E.4 主对话 SSE；接手 `/ws/pty`；断开不杀

## F. 接线与验证（A–E 之后，一个 agent）

- [x] F.1 装配：Boot 注册真实 Registry/Store/Orchestrator；fat jar 打进 `web/dist`
- [x] F.2 `status` 只列托管 worker；主 session 与任务分开
- [x] F.3 走通 `loopaide plan "补测试" --main cursor` → tasks → kick/continue（本机已登录时）
- [x] F.4 确认无 IDE hook/SDK/Automations/`0.0.0.0`/bind 主 session/扫会话目录
- [x] F.5 orchestrator 无 `cursor`/`codex` 字符串（测试或 grep 门禁）
