## Why

控制面骨架已经能 plan / kick / 对话，但操作者走不通一条完整 loop：任务干完仍显示「等待」、下游不 kick；插话会杀掉正在跑的 print-mode；总览一屏堆满日志和 git 文件。人手入口还是 xterm 接手，和 Cursor 原生 Chat UI（队列、停当前轮、打字机）不是同一套体验。

更根本的问题是**没有「循环」**：现在只有一张扁平任务表，看不出这一轮到了哪、目标是什么、验收标准是什么、干完算不算数、要不要再转一轮。目标中途变了也没有地方承接。MVP 要把 loop 做成真正的循环：**七个阶段（F1–F7）× 一张带阶段的任务 DAG**，每段有产物和完成闸，同一 loop 可以多轮。

## What Changes

- 定 loop 对齐 OpenSpec / SDD 四件套：`goal.md` / `spec.md` / `design.md` / `tasks.md`；status 显示缺口；**Loop Apply** 达标才跑。七段是运行闸，不是填表向导。`plan` 只进 spec 态。
- 每段有**产物**与**完成闸**：F1=`goal.md`+`spec.md`，F2=`trigger.json`，F3=`design.md`+`tasks.md`，F4=任务终态+cwd git，F5=`verify.md`，F6=`decisions.md`，F7=`exit.md`。产物不齐不放行。
- **Loop 与 DAG 合成**：`Task.stage` 把节点挂到阶段上；正交任务拆开、冲突域合成。**Loop Apply 一次扇出**：所有 ready 节点并行 kick（每节点独立 subagent session），受 `maxRunning` 限制。
- **kick 需同时满足**：阶段闸（前序阶段已完成）AND DAG（`dependsOn` 全 `done`）。F2 未触发前不 kick 任何执行节点。
- **同一 loop 可多轮**：`loop.round`；F7 `exit.md` 写 `next` 则 `round++` 再转；执行中改 `goal.md`/`spec.md` 会把 F3–F7 标 stale 并要求重写 design/tasks，且**不杀**正在跑的进程。
- 观察层在 `control=human` 时仍 MUST 把 stream 的成功/失败写成 `done`/`failed`（若仍出现 human，只禁止 kick，不禁止记结果）。
- 操作者标记 `done` 后 MUST 立刻 kick 已 ready 的下游任务。
- **放弃 term chat**：Web 不提供接手终端 / xterm / `attachPty` 对话入口。`POST /api/attach` MUST 410，中文说明改用 Chat UI。
- 人机只走 **Chat UI**（仿 Cursor 输入栏，底下仍是 `agent -p`）：打字机、队列、停；模型/@/图片；点文件行或 Mod+L 把选区送进 Chat。不嵌 IDE Composer，不接 Cursor SDK。
- Web 改成**三面**：**总览**、**循环**、**Loop 详情**（未执行 = spec editor + 图 + spec chat；执行后 = 七段运行工作区 + Chat UI）。

## 非目标

- 不做跨 loop Queue、Runs、Logs、Spec、Settings 独立页，不做 Pause loop。
- 不在 Web 里**改**业务代码：Monaco 只做 cwd 短只读预览（无 LSP、无保存）。要验证对不对，引用进 Chat 让 coding agent 给结论。人手改文件仍用「在 Cursor 打开」。四件套 spec 用 textarea，不走 Monaco。
- 不把阶段产物写到仓库根目录，只落在工作区 `loopspec/loops/<id>/`。
- 不做 ETA / Health 这类估算指标。
- 不做交互式 PTY / xterm 接手；不做语音；不把 Cursor IDE Agent / SDK 当 worker。
- 主 agent 仍不得实现业务代码，不得把任务 bind 到 `mainWorkerId`。
- 不改 worker 观察源（仍只吃 CLI JSON stream，不扫 `store.db` / Codex sessions）。
- F2 只做 `manual` 触发，`watch` 触发留字段不实现。
- 不把 SEM 外链筛选做成产品功能；它只是一条真实 loop。
- 不把 CLI TUI 全套体验纳入本 change（Web 闭环优先）。

## Capabilities

### New Capabilities

- （无。七段与产物是 `loop-control-plane` 的扩展，不引入新角色。）

### Modified Capabilities

- `loop-control-plane`: loop 创建即七段；spec 态四件套与完成闸；kick 双条件；`round` 多轮与 goal/spec 变更导致的 stale 回退；人手 `done` 后立即调度下游；Chat UI 不把会话交给 PTY。
- `main-subagent-orchestration`: spec 态加载 loop-spec skill，聊天补 artifacts 直到 apply-ready；`plan` 不写 trigger、不 kick；人说话走队列/停。
- `cli-worker-launch`: Cursor print-mode MUST 带 `--stream-partial-output`；跑着再发送入队；停信号结束当前 `-p` 并保留 chatId；`attach` 不再作为对话入口。
- `cli-web-surfaces`: 三面操作台；未执行 Loop 详情为 spec 态（四件套 editor + DAG 可视化 + spec chat）；执行后为运行态 Chat UI。

## Impact

- 模型：`Loop` 增 `stages`（恒 7 项，含 `status`/`artifact`/`stale`）与 `round`；`Task` 增 `stage`。
- 后端：`DefaultLoopService`（applyEvent/applyExit、`done`→kickReady、阶段闸、run 队列/停）、`LoopStatus.ready`（加阶段条件）、Cursor spawn 加 `--stream-partial-output`、SSE 推 delta。
- API：新增 `POST /api/stage/artifact`、`POST /api/stage/advance`、`GET /api/spec/status`、`POST /api/apply`；`GET /api/state` 返回 `stages` / `currentStage` / `round` / spec 缺口；`POST /api/continue` 入队不杀；新增停当前轮；`POST /api/attach` 410。
- 存储：四件套 + `trigger.json` + 运行产物落在工作区 `loopspec/loops/<id>/`；索引在 `$LOOP_HOME`；附件落 `inbox/`；历史 loop 启动时补齐七段并把旧 `discover.md`/`tasks[]` 迁到四件套。
- 前端：`web/src/App.tsx` 拆成总览 / 循环 / Loop 详情；Composer 风格 Chat UI；去掉 xterm 接手；cwd 预览可嵌只读 Monaco。
- 测试：阶段闸、F2 未触发不 kick、`plan` 不 apply、缺标准 apply 失败、齐后 apply 才 kick、人手 done 立刻 kick、跑着发送入队且 pid 仍在、停后 session 仍可 resume、delta 只认打字机事件、改 goal 使 F3–F7 stale 且活进程仍在。
- 依赖：Web 可加 Monaco（只读）；不用 xterm 接手。
