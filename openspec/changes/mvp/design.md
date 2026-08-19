## Context

`watch-cursor-codex-agents` 已经把主 agent / subagent / daemon / Web 骨架落地。操作者用真实 loop 时闭环断在四处：

1. 观察结果被 `control=human` 丢掉，干完的任务仍显示「等待」，下游永不 kick。
2. 「插入对话」会 `destroyForcibly` 正在跑的 print-mode；接手终端又是另一套连接，体验不是 Cursor Chat UI。
3. 总览把任务表、对话、日志、git 文件叠成一页。
4. **没有循环**：只有一张扁平任务表，看不出这轮到哪了、验收标准是什么、要不要再转一轮；目标中途变了没有地方承接。

职责边界：主 agent 从工作区直接维护 loop Markdown 产物（规划、拆任务、技术设计、验证结论）。禁止自己写业务代码；用户要求实现时必须写入 `tasks.md` 委派给 subagent，不得以超出当前 loop 范围拒绝。daemon 独占运行时状态、拉起与观察；不 bind 主 session；观察只吃 CLI JSON stream。

本 design 把 loop 定义成 **七个阶段（F1–F7）× 一张带阶段的任务 DAG**。**定 loop** 对齐 OpenSpec / SDD：四件套 `goal.md` / `spec.md` / `design.md` / `tasks.md`；聊天不断完善；`status` 显示离 apply-ready 还差什么；达标后 **Loop Apply** 才开跑。

## Goals / Non-Goals

**Goals:**

- 每个 loop 天生有七段骨架；每段有产物与完成闸，不齐不放行。
- Loop 与 DAG 合成一套：节点挂在阶段上，同阶段可并行，跨阶段可依赖。
- 同一 loop 可多轮；执行中可改目标并回退，不杀正在跑的进程。
- 终态以 stream / 人手标记为准；下游 ready 立刻 kick。
- 定 loop 对齐 OpenSpec / SDD 四件套：聊天不断完善 `goal.md` / `spec.md` / `design.md` / `tasks.md`，apply-ready 后才 Loop Apply。
- 人机只走 Chat UI：打字机、队列、停当前轮；不做 term chat。

**Non-Goals:**

- Queue/Runs/Logs/Settings 独立页、Monaco/LSP **改业务代码**、交互式 PTY/xterm 接手、语音、CLI TUI 全套、SEM 产品化、归档增强。Monaco 只读预览见 D10。
- 嵌 Cursor IDE Composer、改用 Cursor SDK、把说话交给 IDE Agent。
- 阶段产物写进业务仓库；ETA/Health 估算；F2 的 watch 触发。
- 改变观察数据源（仍只吃 CLI JSON stream）。

## 定 loop：OpenSpec 式 skill → 完善 spec → Apply

操作者不是填 F1–F3 向导，而是跑一个 **loop-spec skill**（主 agent 系统提示 + 闸清单），和 OpenSpec 的 propose / status / apply 同一心智：

| OpenSpec / SDD | Loop spec 落盘（同一套四件套） |
| --- | --- |
| `proposal.md` | `goal.md` — 一句话目标 + 为什么 |
| `specs/**/spec.md` | `spec.md` — 可判定成功标准（F5 逐条对照） |
| `design.md` | `design.md` — 怎么拆、不做哪些、已知阻塞 |
| `tasks.md` | `tasks.md` — 带 `stage` 的 DAG（人读源） |
| `openspec status` | spec 态缺口：缺标准 / 有环 / 无 prompt… |
| `/opsx:apply` | **Loop Apply** 写 `trigger.json` 并 kick |
| 实现期改代码 | 运行态节点 Chat UI（subagent） |

主 agent 像 openspec-propose 一样直接维护 artifacts：每轮对照 skill 读写当前 loop 的 Markdown，报告还缺什么。它不得 Apply、kick，也不得自己写业务代码；用户要求实现时更新 `tasks.md` 委派。daemon 再算一遍闸；**只有人**点 Loop Apply。

```
新建 loop / plan --new
        │
        ▼
  加载 loop-spec skill（闸清单 + 拆图规则）
        │
        ▼
  spec chat 多轮 + editor 手改 + 行引用
        │  每轮：读盘上 artifacts → 补写 → notes 已齐/仍缺
        ▼
  DAG 可视化（tasks[] 的渲染）
        │
        ▼
  GET /api/spec/status = apply-ready？（F1+F3 闸，harness 算）
        │ 否 → 继续聊 / 改 editor（Apply 禁用，悬停中文缺口）
        │ 是 → 「Loop Apply」可点
        ▼
  Loop Apply = 写 trigger.json + 进运行态 + 并行 kick 所有 ready 节点
```

### Skill 合同（`prompts/loop-spec.txt` + 现有 `main.txt`）

Spec 态每次 `plan` / `tick` / spec chat 都加载。运行态主对话改回普通监督，继续直接维护 Markdown 产物，不再用这份「填到 Apply」清单。

**每轮必须：**

1. 读盘上四件套 `goal.md` / `spec.md` / `design.md` / `tasks.md`、用户本轮话、以及 harness 内联的 `path:line` 原文。人在 editor 改过的字 MUST 作为事实，不要无故整篇重写。
2. 直接补写四件套：目标、可判定标准、设计说明、无环 DAG（每节点 `stage`）。验收类落 `f5`。**为并行拆**：正交、不共享未提交文件的活才拆成多条且 `dependsOn` 为空；会改同一批文件的合成一条，不要用 `dependsOn` 给同一冲突域排队。每个 `f4`/`f5` 有自己的 `assignee`（cursor/codex）和独立 session；同类 assignee 可以同时跑多个。主 agent 不得当 assignee。
3. `tasks.md` 每个任务精确使用 `## <id> <title>`，字段依次为 `- stage:`、`- assignee:`、`- dependsOn:`、`- prompt:`，prompt 正文缩进。新增 pending 任务由 daemon 启动；修改 stuck / failed 任务的 prompt 表示请求沿用原 session 继续。
4. 最终回复用普通用户可读文本列 **已齐 / 仍缺**，不返回 supervisor JSON envelope。缺一条就不要写「可以执行了」。
5. **禁止**：写 `state.json` / `trigger.json`、PID、session ID、worker ID 或任务运行状态；禁止 kick、启动任务、把自己当 assignee或声称已经开始跑。
6. 主 agent 可以写 loop Markdown（技术设计、验证、决策），禁止自己写业务代码。用户要求实现某事时必须更新 `tasks.md` 委派，不得以超出当前 loop 范围拒绝。

**Apply-ready 清单**（与 F1+F3 闸同一套；主 agent 自报，**harness 再算**，以 harness 为准）：

| 缺口 code | 过闸条件 |
| --- | --- |
| `missing_goal` | `goal.md` 目标非空 |
| `missing_criteria` | `spec.md` 至少一条可判 pass/fail 的成功标准 |
| `unparseable_tasks` | `tasks.md` 能解析出 `id/title/stage/assignee/prompt/dependsOn` |
| `cyclic_graph` | 解析后的图无环 |
| `missing_assignee` / `missing_prompt` | 每个 `f4`/`f5` 有 assignee 且 prompt 非空 |
| `no_act_work` | 至少一个 `f4` 节点，或 `design.md` 明写「无需 Act」 |
| `invalid_citation` | 若 `spec.md` 或 chat 带了 `path:line`，路径在工作区内且行号合法 |

引用不是过闸必需。`f2` 不在这份清单里——有 `at` 只来自 Loop Apply。

**人：** 继续 chat 或改四个 md，直到 status 无缺口；然后 **Loop Apply**（Web 或 `loopaide apply`）。`loopaide plan` / Web 新建只进 spec 态，**不** Apply。

- **Spec editor**：四个 md 分页（goal / spec / design / tasks），和 OpenSpec change 目录同一心智。下一轮 turn 必须吃到人改的字。DAG 可视化是 `tasks.md` 的渲染；改图写回 `tasks.md`。
- **Status**：`GET /api/spec/status`（并嵌进 `GET /api/state`）；未 Apply 时 `loopaide status` 打缺口，等同 `openspec status --change`。
- **Loop Apply**：闸不过 → 4xx + 中文 `gaps`，不写 `at`。通过 → 写 `{ kind: "manual", at, by }`，然后 **一次 `kickReady` 扇出**：所有已 ready 的执行节点同时拉起（每节点独立 print-mode session），直到 `loop.maxRunning`（默认 4）或全局 `LOOP_MAX_RUNNING`（默认 8）。不是按顺序一次 kick 一个等人点。剩下的 pending 等名额或依赖。
- **两态**：未 Apply = spec 态；已 Apply = 运行态。改 `goal.md` 或 `spec.md` 使 F3–F7 stale 后回到 spec，再 Apply 一轮。

### 四件套格式

七个 Markdown 产物都落在工作区 `loopspec/loops/<id>/`，不写到仓库根目录：`goal.md`、`spec.md`、`design.md`、`tasks.md`、`verify.md`、`decisions.md`、`exit.md`。主 agent 可直接维护这些文件。daemon 独占 `state.json`、`trigger.json`、PID、session ID、worker ID 与任务运行状态。

`goal.md`：首段一句话目标；可跟「为什么」。不含成功标准。

`spec.md`：成功标准列表，每条一个稳定 `id`（`C1`…），可挂 `path:line`。F5 `verify.md` 按这些 id 给 pass/fail。

`design.md`：为什么这么拆、已知阻塞、哪些不做；无需执行时写「无需 Act」。

`tasks.md`：每个任务一个 `## <id> <title>` 段，随后依次为 `- stage:`、`- assignee:`、`- dependsOn:`、`- prompt:`，prompt 正文缩进。运行态 `state.tasks` = daemon 解析结果 + 运行时字段。解析失败 = `unparseable_tasks`。


## 七段：做什么、怎么做

### 共通机制

- **产物落盘**：工作区 `loopspec/loops/<id>/`。Spec 四件套：`goal.md`、`spec.md`、`design.md`、`tasks.md`。Apply：`trigger.json`。运行态：`verify.md`、`decisions.md`、`exit.md`。索引仍在 `$LOOP_HOME/index.json`。旧目录 `$LOOP_HOME/loops/` 或 `$LOOP_HOME/loopspec/loops/` 在读取时迁到工作区。
- **界面位置**：
  - **Spec 态**（未执行）：左 spec editor，中/下 DAG 可视化，右 spec chat。阶段条可看但不是填表向导。
  - **运行态**（已 F2）：左该段产物或只读 Monaco，右节点/主 Chat UI，下该段 DAG 节点。点文件或 Mod+L 送进 Chat（见 U5）；验证走 agent；人手改文件仍用「在 Cursor 打开」。
- **三种手**：`人`（编辑产物 / 点按钮 / Chat UI）、`主 agent`（Chat UI 里直接维护七个 Markdown，规划与拆任务；禁止自己写业务代码，实现写入 `tasks.md` 委派）、`subagent`（被 kick 执行 DAG 节点，人通过同一套 Chat UI 说话）。daemon 独占运行时状态、观察、kick、排队和停当前轮。
- **推进**：`POST /api/stage/advance` 校验完成闸；不过返回中文原因，不放行。
- **数据流**：`goal.md` + `spec.md` + `design.md` + `tasks.md` → `trigger.json` → DAG 执行 → cwd git/stream → `verify.md` → `decisions.md` → `exit.md` + `loop.status`。

### F1 Goal — 把「想要什么」变成可判定的标准

- **做什么**：定目标和验收标准，作为后面所有 prompt 与 F5 判定的唯一依据。
- **怎么做**：新建即进 spec 态。人在四个 md 里写、或 spec chat 让主 agent 起草；可 **引用工作区任意文件行**。不必单独「推进 F1」才能聊拆图——四件套在同一 spec 会话里一起长。`loop.goal` 与 `goal.md` 首段同步。
- **产物**：`goal.md`（一句话目标）+ `spec.md`（可判 pass/fail 的成功标准；可挂 `src/Auth.java:88` 这类行引用）。
- **过闸**：`goal.md` 目标非空 且 `spec.md` 至少一条成功标准。引用不是过闸必需；有引用则路径必须落在工作区内。
- 通常无 DAG 节点。标准写得没法验证 → F5 必卡，应在此改。行引用让 F5 知道去哪找证据。

### F2 Trigger — 决定什么时候开始跑

- **做什么**：把「写目标」和「自动执行」分开，避免边写边被 kick。
- **怎么做**：spec 达到 apply-ready 时，人点 **Loop Apply**（或 `loopaide apply`）。harness 校验 F1+F3 闸，通过才写 `trigger.json`，立刻 `kickReady`：**同一次 Apply 把所有 ready 的 `f4`（及同段无依赖节点）并行拉起**，每个任务一个 subagent session。MVP 只做 `manual`。闸不过：中文列出缺口，仍留 spec 态。
- **产物**：`trigger.json` = `{ kind: "manual", at, by }`。
- **过闸**：有 `at`。未 Apply 前任何执行节点不 kick。F1+F3 未过时 Loop Apply 失败，不写 `at`。
- 通常无 DAG 节点。回退再入时本轮已触发则不必再点。

### F3 Design — 把目标拆成一张带阶段的 DAG

- **做什么**：产出任务图：每个节点属于哪段、谁执行、prompt、依赖谁。全流程唯一定义「要干哪些活」的地方。阶段 id 仍是 `f3`。
- **怎么做**：spec chat 持续 upsert 四件套；人可改 `design.md` / `tasks.md` 或在图上改 assignee/prompt/依赖。拆图默认朝 **Apply 后多 agent 并行**：无依赖的 `f4` 会一起跑。未执行前改图不 kick。
- **产物**：`design.md`（为什么这么拆、哪些并行、哪些必须串）+ `tasks.md`（图的人读源）。`state.tasks` 是解析结果加运行时字段，不是另一份图。
- **过闸**：`tasks.md` 可解析且无环；每个 `f4`/`f5` 节点有 assignee 且 prompt 非空；至少一个 `f4` 节点，或 `design.md` 明写「无需 Act」。
- 主 agent 不得排进执行者（`workerId != mainWorkerId`）。每个任务 kick 后 `workerId` 互不相同。

### F4 Act — subagent 真正改代码

- **做什么**：跑执行类节点，产生工作区实际改动。
- **怎么做**：Apply 后内圈 watch 每 ~2s：阶段闸开 + `dependsOn` 全 done + `control=harness` → kick subagent（print-mode + 打字机 stream）。**多节点同时 running 是常态**；人点某个节点才打开该节点 Chat。发送/停只作用于当前选中节点的那一条 session，MUST NOT 停掉其它并行 agent。观察不准时 `done`/`fail` 纠正（`done` 立刻 kick 下游）。不接手终端。
- **产物**：每个 F4 节点终态 + 任务 cwd 的 git 改动（`/api/changes`，可「在 Cursor 打开」看 diff）。不强制 markdown。
- **过闸**：该段节点全 `done`。任一 `failed`/`stuck` → 段不完成，loop `blocked`，内圈 tick 主 agent 判断。
- 这段节点通常最多，但只是 DAG 的一列，不是唯一能放任务的地方。

### F5 Verify — 拿 F1 的标准逐条判

- **做什么**：不是再跑一遍代码，是逐条核对 `spec.md` 成功标准，每条给结论和证据。
- **怎么做**：F5 节点（常 `dependsOn` 某个 F4 节点）跑测试/检查；也可人手勾。主 agent 直接汇总写入 `verify.md`。
- **产物**：`verify.md` — 每条标准一行：pass/fail + 证据（命令、输出摘要、路径）。
- **过闸**：F1 每条标准都有结论**且全部 pass**；该段节点全 `done`。
- **不过怎么办**：默认回 **F4**（Chat UI continue 或加修复节点）；图不对回 **F3**；标准写错回 **F1**（触发 stale）。`spec.md` 若带了 `path:line`，证据优先对那一行。

### F6 Persist — 把这轮的判断留下来

- **做什么**：记录「为什么这样收的」。运行时 `state.json` harness 一直在写，这段要的是**给人看的决策**。
- **怎么做**：daemon 提供节点终态等运行时事实，主 agent 或人直接维护 `decisions.md`。
- **产物**：`decisions.md` — 关键决策、放弃了什么、留给下轮的话。
- **过闸**：`decisions.md` 非空。

### F7 Exit — 收口，并决定还转不转

- **做什么**：给这轮定性，决定 loop 结束还是再转一轮。
- **怎么做**：F5 全 pass 后主 agent 直接起草 `exit.md`，人确认点「结束」或「再转一轮」。
- **产物**：`exit.md` — 结束原因（完成 / 放弃 / 仍 blocked）、残留风险、`next:` 字段（`f1` / `f3` / 不写=停）。
- **过闸**：`exit.md` 非空。写停 → `loop.status=done`，内圈不再 kick；写 `next` → `round++` 从该段再转。
- **硬约束**：没写 `exit.md` 不允许把 loop 标 `done`。

一句话：loop-spec skill 下聊天补 artifacts → status 达标 → Loop Apply → F4 干活 → F5 拿标准判 → F6 记决策 → F7 收口或再转。

## 如何循环（两层）

不是单向向导。**Loop 对象一直活着**，转的是轮次和阶段，不是新建 loop。

**内圈 — harness `watch`（已有，约 2s）**

```
观察 stream / exit
  → 记分 done/failed（D1，human 也记）
  → 阶段闸已开且 DAG ready → kick
  → needsJudgment 且主 Chat UI 未占用一轮 turn → tick 主 agent
  → 再观察
```

人插手（Chat UI 发送/停、完成/失败）插在内圈，不另开循环。发送不杀正在跑的 `-p`。

**外圈 — F1–F7 产物闸 + 回退 + 再入**

```
F1 ─→ F2 ─→ F3 ─→ F4 ─→ F5 ─→ F6 ─→ F7 ─┬─ 停 → loop done
 ↑           ↑      ↑      │              └─ next → round++ 回 F1/F3
 │           └──────┴──────┘  F5 fail 回 F4（修）或 F3（改图）
 └────────────────────────── 改 goal.md / spec.md：F3–F7 stale，需重写 design/tasks
```

- **前进**：当前段产物齐且该段 DAG 全 done → 下一段。
- **多轮**：`loop.round` 从 1；F7 `exit.md` 写 `next: f1|f3` → `round++` 从该点再转；写停 → `loop.status=done`。
- **执行中改目标或标准**：F1 重开，**F3–F7 标 stale**（不再当闸），F2 本轮已触发则保留。必须重写 `design.md`/`tasks.md` 并再 Apply 才能 kick 新图。
- **正在跑的节点**：改目标或回退 **不杀**活进程。新图不再需要的节点由人手 `fail` 或主 agent 标 fail；仍需要的可 continue。
- **stale**：被标 stale 的段不算 done；当前段 = 第一个未完成或已过期的 Fn。Overview 显示 `Fn · round N`。

主 agent 在内圈被 tick 时可以直接改七个 Markdown 产物。新增 pending 任务由 daemon 启动；修改 stuck / failed 任务的 prompt 请求 continuation。主 agent 禁止自己写业务代码；用户要求实现时必须委派。

## Loop × DAG

- **Loop**：固定七段槽 + 当前段 + `round`。新建即可见，空槽也在。
- **DAG**：`Task.stage` + `Task.dependsOn`。任意段可挂 0..n 节点；同段可并行；跨段边合法（如 F5 验收节点 `dependsOn` F4 的 `t1`）。
- **ready/kick 双条件**（在现有 prompt/assignee/`control=harness`/非 main 之上）：
  1. **阶段闸**：`task.stage` 的前序段全部完成（含 F2 已触发）。
  2. **DAG**：`dependsOn` 全 `done`。
- **段完成**：产物齐 且 该段节点若存在则全 `done`。空槽不能空点「完成」混过。
- Chat UI 发送 / 停 / 完成 / 失败：**对所有段的节点**生效，不限 F4。

## 用户路径

```
打开 Web → 总览看板
  ├─ 无 loop → 新建（一句话目标 [+ 主 agent]）→ Loop 详情 spec 态
  └─ 有 loop → 循环列表点卡片 use → 未执行则 spec 态，已执行则运行态
                │
                ▼
        spec editor + spec chat 长出 loop spec
        DAG 可视化跟着更新（可 @ 行引用）
                │
                ▼
        Loop Apply（F1+F3 闸过才写 F2）
                │
                ▼
        并行 kick 所有 ready 的 F4（各一条 subagent session）
      ┌──────────┼──────────┐
      ▼          ▼          ▼
    Chat UI    停当前轮    完成/失败
    （打字机）   │          │
      │          │          ▼
      │          │      下游立刻 kick
      └────┬─────┘
           ▼
     跑着再发送 → 入队，等本轮 result 或被停再跑
                │
                ▼
        F5 逐条判 → 不过回 F4/F3/F1
                │
                ▼
        F6 记决策 → F7 收口或 next 再转
```

### U0. 打开

浏览器打开 `http://localhost:8787/`（只绑 127.0.0.1）。

- **看见**：**总览**看板。跨 loop 高层信息：loop 计数（running / blocked / done）、需要人看的（卡住、失败、Chat UI 队列非空）、每条 loop 一行（goal、当前 `Fn · round N`、主 agent）。
- **不看见**：长日志、git 全量、chat、任务表。
- **空**：中文提示新建，或 `loopaide plan "<目标>"`。
- **刷新**：回总览。

### U1. 循环列表与新建

**列表**：侧栏「循环」→ 卡片网格 + 搜索。卡片显示 goal、当前段（如 `F5 Verify`）、`round`、DAG 节点计数（可拆 running/blocked）。

**选中**：点卡片 → `POST /api/use` → Loop 详情；未执行进 spec 态，已执行进当前运行段。

**新建**：弹窗必填目标。

- 发现一种可选主 agent → 自动选，请求带该 `main`。
- 发现多种 → 下拉必选（Web 无 TTY 编号）。
- 一种都没有 → 创建失败，中文提示安装 `agent`/`codex`。
- 提交：`POST /api/plan` `{ new: true, goal, main }`。旧 loop 不停、不归档。
- 成功后 `use` 新 loop 并进 Loop 详情 **spec 态**。**不** Apply、**不** kick。主 agent 按 loop-spec skill 可先起草一轮，status 未 ready 时 Apply 禁用。

主 agent 不得出现在任务执行者里；任务 `assignee` 是 subagent kind，session ≠ `mainWorkerId`。

### U2. Loop 详情

**Spec 态**（`trigger.json` 无 `at`，或 F3–F7 stale 需重拆）：

```
顶：goal + spec · round N + 缺口摘要 + 「Loop Apply」+ 一处「在 Cursor 打开」
左：loop spec editor（`goal.md` / `spec.md` / `design.md` / `tasks.md` 分页）**或** cwd 只读行视图（工作区代码，Mod+L 进 spec chat）
中/下：DAG 可视化（按段 + 依赖；非法边/缺 prompt 标红）
右：spec chat（主 agent；打字机、队列、停、@ / Mod+L）
```

**运行态**（已执行）：

```
顶：goal + 当前 Fn · round N + 一处「在 Cursor 打开」
F1 … F7 阶段条（运行时进度；点段换工作区）
左：该段产物或只读文件行视图
右：Chat UI — 默认主对话；选中节点则对该节点
下：该段节点（完成 / 失败）
底部：「推进到下一段」
```

- 点阶段只换运行态工作区，不跳页。Spec 态不靠逐段填表前进。
- Chat / spec chat 打字机走 SSE。
- 侧栏：总览、循环、main、运行态下当前段节点。点循环回列表。
- 状态 2s 轮询 `/api/state`。`pending` 表示还没跑或在等阶段/依赖，不是「人在等」。

### U3. 节点自己跑（人不用点 kick）；Apply 扇出并行

ready = `pending` + 非空 prompt + assignee 已发现 + `control=harness` + 非 `mainWorkerId` + **阶段闸已开** + `dependsOn` 全 `done` + 未超 `maxRunning`。

- **Loop Apply** 写 `at` 后立刻一次 `kickReady`：把当前所有 ready 节点并行 spawn，每个独立 `workerId` / `-p`。未超上限就一次拉起多条，不要串成队列「做完再 kick 下一条」。
- 任一节点变 `done`（stream / 成功退出 / 人手）立刻再 `kickReady`（下游或等名额的兄弟节点）。
- 某段全部完成 → 该段可 advance；advance 后下一段的节点变得 ready，立刻并行 kick。
- `f5` 仍受阶段闸：F4 没全 done 时验收节点不跑。
- `control=human` 的节点不 kick（若仍出现；Chat UI 正常不置 human）。
- 主 session 正在跑一轮 `turn` 时，新的 plan/tick/chat 入队或等待，不得再 `--resume` 抢同一 `mainWorkerId`。主 agent **不**占用 `maxRunning` 名额里的执行槽（执行槽只计 subagent 任务）。
- 上限：每 loop `maxRunning` 默认 4；进程级 `LOOP_MAX_RUNNING` 默认 8。超了的 ready 任务保持 `pending`，有名额再 kick。

### U4. 插手（Chat UI，一条连接）

人机只走 print-mode Chat UI，**不做 term chat**。`POST /api/attach` MUST 410。

**运行态 Chat 顶栏 — 并行 agent 态**（仿 Cursor 多任务条，数据只来自 CLI stream）：

```
Explored 13 files · 1 search
• t1 实现登录     cursor / grok-4.6    Reading src/Auth.java
:: t2 补文档       codex               Writing docs/login.md
```

- 列出当前段所有 `running`（及队列非空）的节点：标题、assignee、模型（spawn 时的 `--model`，没有则 kind）、**一句活状态**。
- 活状态从该节点最新 `tool_call` / assistant 摘要来：Read → `Reading path`；Grep/search → `Explored N files, M search`；Write → `Writing path`；空闲排队 → `队列 1`。不是 IDE 内部 agent 列表，不扫 `~/.cursor`。
- 点一行 → 切到该节点 Chat（打字机 + 工具卡）。停/发送仍只打当前选中那条。
- Spec 态只有主 agent 一轮 turn 时，同样一条（主对话进行中）。
- 节点 `done`/`failed` 从条上掉下去，DAG 里仍能点开历史。

输入栏仿 Cursor（不是嵌 IDE）：Agent / Plan / Ask（`--mode`；不传 = Agent）、模型（`--model`）、`@` **引用工作区任意文件的任意一行或行范围**（`path:line` / `path:start-end`；纸夹无行号则整文件路径）、粘贴/上传图片落到 `$LOOP_HOME/loopspec/loops/<id>/inbox/` 后带绝对路径、`/` 把本机 `SKILL.md` 拼进 prompt。不做语音。不嵌 Composer、不开 LSP。cwd 代码窗可用 **只读 Monaco**（见 D10）。

**引用范围是 loop 的 cwd（业务仓），含子目录里的代码文件**，不限于 git 已改文件，也不限于四件套 md。Spec 态和运行态同一套：`@` 选文件、或左边「工作区」列出 cwd（跳过 `node_modules` / `.git` 等），点开只读行视图，Mod+L 插入到当前 Chat（spec chat 或任务 chat）。路径逃出 cwd → 中文错误。七个 loop Markdown 产物在工作区 `loopspec/loops/<id>/`，用 spec editor 或主 agent 直接维护。

发送前 harness 按 cwd 读出被引行（范围默认扩前后各 2 行，单段上限约 80 行）写进 prompt 围栏。路径逃出工作区或行号越界 → 中文错误，不发送。气泡里引用可点，打开只读行视图并滚到该行。F1 写标准、主对话、任务对话同一套引用。

从文件进 Chat（Cursor 手感）：点 git 改动、工具卡路径、`@` 选文件，左边打开 **只读 Monaco**（高亮、行号；`readOnly`，不能改、不能存）。

- 单击一行 → 只移动光标，MUST NOT 插入 Chat。
- 快捷键 **Mod+L**（macOS ⌘L，其它 Ctrl+L）：把当前行或选中的行范围送进 Chat 并聚焦输入框。
- **要验证对不对**：把引用发进当前 Chat，让 coding agent（spec 态=主 agent 判断；运行态=对应 subagent）去看、跑、给结论。Web 里 MUST NOT 改这段代码。
- 人手坚持自己改：仍用「在 Cursor 打开」。不另开 IDE Agent 会话。

打字机：Cursor spawn/resume MUST 带 `--stream-partial-output`。只把 `type=assistant` 且有 `timestamp_ms`、无 `model_call_id` 的 delta 经 SSE 追加到气泡；另两种 assistant flush 丢掉。`result` 仍是记分终态。Codex 无同等 delta 则整段气泡。

工具详情（和 Cursor 原生一样夹在对话里，不另开日志页）：`tool_call.started` 立刻出一张工具卡（种类 + 关键参数：路径、命令摘要）；`completed` 补结果摘要。至少要能看见：

| 工具 | started | completed |
| --- | --- | --- |
| Read | 路径 | 行数 `totalLines`（超限则标明） |
| Write / StrReplace | 路径 | 写入/新建行数、字节 |
| Shell | 命令摘要 | 退出码；stdout 截断短摘要 |
| 其它 | 工具名 | 成功/失败一句 |

`call_id` 把 start/complete 收成同一张卡。Chat **不**把文件全文或超长 stdout 塞进气泡；点工具卡路径打开只读行视图。这些卡只给人看，不改任务 `status`。

| 人想做什么 | 入口 | 系统 |
| --- | --- | --- |
| 看过程 | Chat UI | SSE 打字机 + 工具卡（路径、行数等） |
| 空闲时说话 | 发送 | 立刻 `-p --resume` 同一 `session_id` |
| 跑着再说话 | 发送 | **入队**，MUST NOT `destroyForcibly` |
| 停当前轮 | 停 | 信号结束当前 `-p`，保留 chatId；队列下一句接着跑 |
| 观察错了 | 完成 / 失败 | `done` 立刻 kick 下游；`fail` 不 kick |

主 agent 与任务各一块同样的栏，session 分开。主 agent 维护 loop Markdown 并拆任务；禁止自己写业务代码，实现必须通过 `tasks.md` 委派。禁止 bind `mainWorkerId` 当任务。

### U5. 看代码

左边 **只读 Monaco** 看 cwd 下任意文件（含子目录）；引用进 Chat 用 Mod+L，不要单击即送。spec 态可从四件套 textarea 切到这张工作区视图。Monaco MUST `readOnly`，MUST NOT 接 LSP，MUST NOT 提供保存。超大文件可截断预览并中文说明去 Cursor 看全文。改代码：Chat 让 agent 改，或「在 Cursor 打开」=`cursor <cwd>` / `cursor -g path:line`。不启动 IDE Agent，不改 `workerId`。没有 `cursor` 则打开编辑器失败（中文），只读窗仍在。不做完整 IDE 文件树：一层目录列表 + 进入子目录即可。

### U6. 收尾与再转

- F5 全 pass → F6 记决策 → F7 写 `exit.md`。
- `exit.md` 写停 → loop `done`，内圈不再 kick，仍可打开看产物。
- 写 `next: f1|f3` → `round++`，回该段继续；F3 重拆图后又开始 kick。
- 任一节点 `failed`/`stuck` → loop `blocked`；人可在该节点继续、或主对话让主 agent tick。
- 卡在 pending 但产物已在：点「完成」，不自动改历史。

## Decisions

### D1. human 只挡调度，不挡记分

- **选择**：`applyEvent` 在 terminalSuccess/Failure 时无论 `control` 都写 `done`/`failed`。Chat UI 正常不置 `control=human`。若 CLI 或旧状态仍带 human：`applyExit` 失败/非 0 → failed；已声明 success → done；exit 0 且无 success → 保持现状。
- **理由**：记分只认 stream。以前接手 PTY 不吐 `result`，任务会永远 pending。
- **替代**：再做 term chat → 继续丢终态。

### D2. 人手 done 同步 kickReady

- **选择**：`POST /api/done` persist 后立刻 `kickReady`。`fail` 只 persist。
- **理由**：点「完成」就是在修漏记，下游应马上跑。
- **替代**：等 watch → 点了没反应。

### D3. 放弃 term chat；Chat UI 独占 print-mode

- **选择**：Web 去掉接手终端。`attach` 410。一条 session 同时只有一轮 `-p`。发送在 busy 时入队；停用信号取消当前进程，不清 `workerId`。Cursor MUST `--stream-partial-output`，Web 用 SSE 打字机，并用同一条 stream 渲染工具卡（Read 行数等）。
- **理由**：`-p` 关 stdin，接不上 TTY；`--resume` 抢同一 chatId 会伤正在跑的进程。Cursor 原生是队列 + 停当前轮，不是杀进程再开 term。
- **替代**：继续 xterm 接手 → 两套界面、记分断裂。

### D4. 三面 IA：总览 / 循环 / Loop 详情

- **选择**：总览 = 跨 loop 高层看板（默认首页）；循环 = 管理与新建；点卡片进 Loop 详情 = 七段工作区。见 U0–U2。
- **理由**：原型把当前 loop 的七段工作区叫 Overview，导致「全局」和「单 loop 工作区」挤在一个词里。拆开后：要纵览去总览，要干活进详情。
- **替代**：保持两页（列表 + 堆叠总览）→ 看不出循环，日志/git/chat 继续互相挤。

### D5. 进门进 spec 态，不自动跑

- **选择**：默认总览；刷新回总览。新建必填一句目标；一种主 agent 自动选，多种下拉必选，没有则失败；建完进 spec 态（editor + chat + 图），不 kick。
- **理由**：定 loop 就是把 spec 聊出来。建完立刻拆任务并跑会在标准未定时烧 token。
- **替代**：F1→F2→F3 填表向导 → 不像 editor+chat，spec 被拆碎。

### D10. Monaco 只读预览；验证交给 coding agent

- **选择**：cwd 代码窗嵌 Monaco，配置短：`readOnly: true`，无 minimap 也可，**无 LSP、无补全、无保存、无 format**。四件套 spec 仍用 textarea。怀疑代码有问题 → 引用进 Chat，agent 去验证并给结论（pass/fail + 证据），人在 Web 里不改业务文件。
- **理由**：要语法高亮和点行引用，不必做成浏览器 IDE。验证是 F5 / 任务 chat 的活，写进 Monaco 会绕过 DAG 和记分。
- **替代**：纯 textarea 行视图 → 大文件难读；可写 Monaco → 人在 Web 里修 bug，和「agent 执行」打架。

### D11. Apply 扇出多 agent；拆图为并行服务

- **选择**：Loop Apply 一次 `kickReady` 拉起所有 ready 执行节点（独立 session），直到 `maxRunning` / `LOOP_MAX_RUNNING`。loop-spec 拆图：正交且无共享未提交文件 → 多条、空 `dependsOn`；冲突域合成一条。同类 assignee 可并行。停/发送只打当前选中节点。
- **理由**：定 loop 的价值就是一张能并行的图；Apply 若串行 kick 就浪费了拆图。
- **替代**：Apply 只 kick 第一个任务、等人点「下一个」→ 又变向导；所有活塞进一条任务 → 无法并行。

### D9. loop-spec skill + Apply；spec 态是 SDD 四件套

- **选择**：spec 态落盘对齐 OpenSpec：`goal.md` / `spec.md` / `design.md` / `tasks.md`。`state.tasks` 只是 daemon 对 `tasks.md` 的解析 + 运行时字段。主 agent 加载 loop-spec skill并直接维护四件套；最终回复是普通用户文本。`GET /api/spec/status` 列出缺口。`POST /api/apply` 与 `loopaide apply` 仅在 F1+F3 过时写 F2 并 kick。`plan` 不隐含 apply。
- **理由**：和 OpenSpec 同一套「写 spec → status → apply」。填表向导会把 spec 拆碎；plan 自动跑会在 spec 未齐时 kick；只把 DAG 藏在 `state.json` 则 editor 对不上 SDD。
- **替代**：单一 `spec.yaml` → 人不习惯；继续 `discover.md` + 内存 `tasks[]` → 和本仓 OpenSpec 心智不一致。

### D6. Loop 与 DAG 合成，而不是两套

- **选择**：`Task.stage` 把节点挂到段上；任意段可有节点；跨段 `dependsOn` 合法；kick = 阶段闸 AND DAG。
- **理由**：只有阶段 → 没法并行、没法表达依赖；只有 DAG → 看不出这轮到哪、没有验收位置。两者是同一张图的「列」和「边」。
- **替代**：任务只能放 F4 → F5 的检查任务无处安放，验收退化成人肉；阶段只做视图不做闸 → F5 会在 F4 没干完时就跑。

### D7. 每段有产物和完成闸

- **选择**：见「七段」。`advance` 校验产物，不齐给中文原因，不放行；F4 用节点终态 + git，不强制 markdown。
- **理由**：没有产物的阶段就是装饰。有了 `spec.md` 的可判定标准，F5 才有东西可判，「做完了吗」才不靠感觉。
- **替代**：阶段只有 `status` 让人点 → 一路点到底，回到今天的「状态撒谎」。

### D8. 同一 loop 多轮；改目标触发 stale 而不是新建 loop

- **选择**：`loop.round`；F7 `next` 再入；改 `goal.md` 或 `spec.md` 使 F3–F7 stale 且要求重写 `design.md`/`tasks.md`；回退不杀活进程。
- **理由**：真实使用里目标常在执行中变。新建 loop 会丢掉已有 session、产物和上下文；就地 stale 能保留历史又强制重新拆图。
- **替代**：F1–F7 只前进 → 改目标只能新建 loop，上下文断裂；改目标即杀进程 → 正在跑的有用工作被浪费。

## Risks / Trade-offs

- [七段对小任务偏重] → F1 可以只写一条标准，F2 一点即过，F3 允许「无需 Act」；空槽不阻塞。
- [产物闸挡住人] → advance 的中文原因必须写清缺什么；人始终可以手改产物直接补齐。
- [stale 误伤] → 只有 `goal.md` / `spec.md` 实际变化才置 stale；F2 不 stale；活进程不杀。
- [tasks.md 解析脆] → 格式保持「`## id title` + 字段列表」；解析失败给 `unparseable_tasks`，人仍可手改。
- [pid 复用] → 同一 `workerId` 同时只允许一轮 `-p`；第二句入队。并行任务各有自己的 pid。
- [人手 done 但活没干完] → 逃生口；stream 成功仍会自动 done。
- [图片 CLI 不吃] → inbox 存文件，prompt 带路径；模型忽略则人仍看得见附件名。
- [delta 重复 flush] → 只追加有 `timestamp_ms` 且无 `model_call_id` 的 assistant。
- [多种主 agent 漏选] → 创建按钮在未选时禁用。

## Migration Plan

- 热更新 daemon + `web/dist`。`~/.loopaide` 不迁移。
- 历史 loop：启动时补齐七段；已有任务无 `stage` 视为 `f4`；`round` 补 1。
- 历史 loop 的 F1/F2：若已有 `goal` 则预填 `goal.md`（标准若写在旧 `goal.md` 里则拆到 `spec.md`）；若有 `discover.md` 则改名为 `design.md`；若有 `state.tasks` 则生成 `tasks.md`。`trigger.json` 视为已触发，避免老 loop 突然不 kick。
- 历史 pending：人手点完成 kick 下游。
- 回滚：旧 jar；回到状态撒谎、插入对话杀进程、xterm 接手、无阶段。

## Open Questions

- 无。七段与产物按上文，定 loop 按 spec 态（D9），代码窗按 D10，Apply 并行按 D11，路径按 U0–U6，技术按 D1–D11。若要「F2 watch 触发」「产物写进业务仓库」「接 Cursor SDK」「可写 Monaco」，另开 change。
