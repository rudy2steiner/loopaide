# 实现任务

依赖：`1` → `2` → `3|4` 可并行 → `5`。

## 1. 模型与存储（七段骨架）

- [x] 1.1 `Loop` 增 `stages`（恒 7 项 `{id, status, stale}`）与 `round`（默认 1）；`Task` 增 `stage`
- [x] 1.2 `FileStore.create` 初始化 f1..f7 与 `round=1`；读旧 loop 时补齐七段、无 `stage` 的任务归 `f4`、`round=1`
- [x] 1.3 旧 loop 迁移：`goal` 非空则预填 `goal.md`（旧标准拆到 `spec.md`）；`discover.md`→`design.md`；已有 tasks 生成 `tasks.md`；`trigger.json` 视为已触发
- [x] 1.4 阶段产物读写落在 `$LOOP_HOME/loopspec/loops/<id>/`：四件套 `goal.md`/`spec.md`/`design.md`/`tasks.md`，加 trigger/verify/decisions/exit；不写业务仓库
- [x] 1.5 单测：新建 loop 有七段、无 trigger、不 kick；旧 loop 补齐后仍可 kick
- [x] 1.6 单测：turn JSON 的 criteria/tasks 落成 `spec.md`/`tasks.md`；手改 `tasks.md` 后下一轮读到；`tasks.md` 坏格式 → `unparseable_tasks`

## 2. 阶段闸与调度

- [x] 2.1 `LoopStatus.ready` 增阶段闸：`task.stage` 的前序段全 `done` 才可 kick
- [x] 2.2 `currentStage` = 第一个非 `done` 或 `stale` 的段；`stale` 段不算 `done`
- [x] 2.3 Loop Apply（`POST /api/apply` / `loopaide apply`）：F1+F3 闸都过才写 `trigger.json`；一次 `kickReady` 并行拉起所有 ready 节点（独立 session），受 `maxRunning`；不过中文缺口；`plan` 不写 trigger。单段 `stageAdvance` 仍按各段闸校验
- [x] 2.4 advance 成功后立刻 `kickReady`（下一段的 ready 节点马上跑）
- [x] 2.5 `goal.md` 或 `spec.md` 变更 → `f1` 重开、`f3`–`f7` 置 `stale`、保留 `f2`；MUST NOT 杀进程、MUST NOT 清 `workerId`
- [x] 2.6 `f7` advance：`exit.md` 有 `next: f1|f3` → `round++` 并清该段起的 `done`；无 `next` → `loop.status=done` 且不再 kick
- [x] 2.7 `applyEvent`：stream `terminalSuccess`/`terminalFailure` 无论 `control` 都写 `done`/`failed`；Chat UI 发送在 pid 活着时入队，不杀进程
- [x] 2.8 `applyExit`：human 下失败/非 0 标 failed，success 标 done；exit 0 且无 success 不得标 idle
- [x] 2.9 `done` persist 后立刻 `kickReady`；`fail` 不 kick 下游
- [x] 2.10 单测：`f4` 未全 done 时 `f5` 任务不 kick；未触发 `f2` 时任何任务不 kick；同段两个 ready 任务并行 kick
- [x] 2.11 单测：人手 `done t1` 后同段 `t2.dependsOn=[t1]` 立刻 running，不经过 watch、不问主 agent
- [x] 2.12 单测：human 任务收到 stream success → `done`；改 goal 后 `f3`–`f7` stale 且活进程仍在
- [x] 2.13 单测：`plan` 产出带 prompt 的 f4 任务也不写 trigger、不 kick；缺标准时 apply 失败；齐后 apply 写 at 并 **并行** kick 多个无依赖 f4（不同 workerId）

## 3. 主 agent 契约与 Chat UI 会话

- [x] 3.1 `SupervisorTurn.TaskSpec` 增 `stage`；`SupervisorJson` 解析 `stage`，缺省仅为旧数据兼容（视为 `f4`）
- [x] 3.2 主 agent 加载 `prompts/loop-spec.txt`（OpenSpec 式 skill：artifacts 清单、拆图规则、每轮列出已齐/仍缺）；不得 Apply、不得写业务代码；验收类任务落 `f5`；图无环且不得自任执行者
- [x] 3.9 `SupervisorJson` 解析 `criteria` / `design`；harness 写入 `spec.md` / `design.md` / `tasks.md`；spec 态 turn 忽略 `continues`
- [x] 3.3 turn 可改写四件套与 verify/decisions/exit，仍不得写业务代码
- [x] 3.4 Cursor spawn/resume 加 `--stream-partial-output`；`parseLine` 调度仍只认 init/tool/result；delta 与工具卡另路给 SSE
- [x] 3.8 单测：read completed 的 transcript 含路径与 `totalLines`，不含全文；write started 先出卡
- [x] 3.5 `continue`：pid 活着则入队，MUST NOT `destroyForcibly`；空闲则 `--resume` 同一 id
- [x] 3.6 停：信号结束当前 `-p`，保留 `workerId`；队列非空则接着跑；Web 去掉接手终端；`POST /api/attach` 410
- [x] 3.7 单测：running 时发送 → pid 仍在且队列长度为 1；停后 workerId 仍在；带 `model_call_id` 的 assistant 不重复追加；attach 410

## 4. API 与 Web 三面

- [x] 4.1 `GET /api/state` 返回 `stages`、`currentStage`、`round`、`applyReady` / `gaps`，任务带 `stage`
- [x] 4.2 `POST /api/stage/artifact`、`POST /api/stage/advance`、`GET /api/spec/status`、`POST /api/apply`；apply 失败返回中文缺口；`loopaide apply` / `loopaide status`（未 apply 打缺口）
- [x] 4.3 默认首页「总览」看板：loop 计数、需要人看的、每 loop 一行（goal、`Fn · round N`、主 agent）；刷新回总览
- [x] 4.4 「循环」页：卡片网格 + 搜索 + 新建；卡片显示当前段、`round`、节点计数；点卡 `use` 进详情
- [x] 4.5 「Loop 详情」spec 态：四件套 editor + DAG + spec chat + 缺口 + Loop Apply；运行态：阶段条 + 产物/行视图 + Chat UI
- [x] 4.6 Loop Apply 同时过 F1+F3 才写 trigger 并 kick；运行态「推进」走 advance，不过闸就地中文原因；产物编辑走 artifact
- [x] 4.8 「在 Cursor 打开」只留一处人手改文件入口；cwd 预览只读 Monaco（无 LSP/保存）；无 xterm 接手；Chat UI：打字机 SSE、工具卡、**并行 agent 状态条**（标题/kind/活状态，点行切会话）、停、队列、Agent/Plan/Ask、模型、`@path:line`、点行进 Chat、Mod+L、纸夹、图片 inbox、`/` skill
- [x] 4.11 单测：`@src/A.java:3` 的发出 prompt 含第 3 行；逃出工作区的路径发送失败
- [x] 4.12 单测或组件测：单击行插入 `@path:line` 并聚焦输入；Mod+L 对选区插入 `path:start-end`
- [x] 4.9 任务行「完成」「失败」走 `/api/done` `/api/fail`
- [x] 4.10 主对话与任务对话同一套输入栏，session 分开；主 agent 默认 ask 模式

## 5. 接线验证

- [x] 5.1 `./mvnw -q test` 覆盖 1.5、1.6、2.10、2.11、2.12、2.13、3.7、3.8、4.11、4.12
- [ ] 5.2 打包 Web+jar，daemon 只绑 `127.0.0.1:8787`
- [ ] 5.3 手工：新建 loop → spec 态不自动跑 → chat/editor 长出标准与可并行图 → Loop Apply → 多个 F4 同时 running
- [ ] 5.4 手工：F4 running 时 Chat UI 打字机与工具卡可见；点 git/工具路径打开只读行视图，单击行进 Chat，Mod+L 引用选区；再发送入队；点停后可再发；无接手终端
- [ ] 5.5 手工：完成卡住的 pending → 下游 kick；F4 未完时 F5 不跑
- [ ] 5.6 手工：F5 写 fail → 不能推进；改 goal → F3–F7 stale 且正在跑的进程仍在
- [ ] 5.7 手工：F7 写 `next: f3` → `round` 变 2 并回到 F3；不写 next → loop `done` 且不再 kick
