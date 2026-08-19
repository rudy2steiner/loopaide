# 实现任务

依赖：账本 → HTTP；wiring / 侧栏组件 / 状态行 可与账本并行。Loop 编排与 loopaide CLI 不在本清单。

并行切分（按文件，禁止跨栏改）：

| 波次 | 任务 | 只许改 |
|---|---|---|
| 1 | 1.1 2.1 2.4 | 新建 `com.loopaide.session` + 其测试 |
| 1 | 4.1–4.3 | `WorkersBeans` `DaemonConfig` `OrchestratorConfig` + `WiringTest` |
| 1 | 3.1 3.5 UI 壳 | 新建 `web/src/Sidebar.tsx`（及测试）+ `index.css` 侧栏样式；不改 `App.tsx` |
| 1 | 3.5 状态模型 | `web/src/loopView.ts` + `loopView.test.ts`（session 行 blocked+activity） |
| 2 | 3.4 | 现有 `ApiController` 的 files/git/skills 查询参数 |
| 2 | 3.2 3.3 3.6 3.7 | `ChatUi.tsx` `api.ts` + Chat 工作区；`App.tsx` 只做侧栏接入 |
| 2a | 1.2 列表/创建 | 新建 `SessionApiController` GET/POST `/api/sessions` + `SessionStore.list` |
| 2b | 2.2 2.3 读账本 | `ApiController` 的 `logs` / `logsStream` 仅 session 分支 |
| 2c | 1.3 5.2 runner | 新建 `SessionChatRunner`（spawn/resume/parse/stop），不改 HTTP |
| 2d | 1.4 chat/stop 接线 | `ApiController` 的 chat / chatSse / stop；`POST /api/sessions/stop` |
| 2e | 单测 | 新建 `SessionChatRunnerTest`、`SessionApiTest`（互不改生产代码） |

## 1. Agent session（不依赖 loop）

- [x] 1.1 session index 落 `$LOOP_HOME/sessions/index.json`：workerId、kind、cwd、时间；pending localId
- [x] 1.2 HTTP API：列出已发现 agent、列出 session（含 activity，供 Chat 列表 blocked+详情）、创建（kind+cwd+mode/model）、按 workerId resume、停当前轮并保留 workerId。不增加 `loopaide` 子命令
- [x] 1.3 实现只走 `SubAgentRegistry` spawn/resume/parse；禁止 Chat 路径 `switch(kind)`
- [x] 1.4 单测：无 loop 时创建 cursor session 并写入用户句；未知 kind 中文失败；stop 后下一句 resume 同一 id

## 2. Session 账本

- [x] 2.1 `$LOOP_HOME/sessions/<sessionId>.jsonl` append-only；pending rename；Ask 两行同 callId
- [x] 2.2 发送与 parser 事件立刻落盘并推同一条 SSE（无订阅也落盘）
- [x] 2.3 `GET` 消息按 sessionId 读全文，删除 foldAskQuestions / persistMainAsk / ndjson 截断当 UI
- [x] 2.4 单测：Ask+skip 刷新仍在；无文件则 events 空；一级 Chat 不依赖 loop `chat.jsonl` import

## 3. Web：flywork 左栏 + 现有 Cursor 工作区

- [x] 3.1 左栏按 flywork `Sidebar`：顶 `+ 新对话`，导航 聊天 / 循环 / 总览，历史任务可滚动。宽 `clamp(170px, 15vw, 280px)`。不做技能/工具/定时/管理后台/钉选/店铺底栏
- [x] 3.2 聊天主区沿用现有 `ide-split`：左 `WorkspaceView`，右 `ChatPanel`（可拖宽）。不引入 flywork `.chat-main` / `.right-panel`。循环/总览只换主区页
- [x] 3.3 `+ 新对话` / 选 agent（默认第一个）即可开聊；不填 loop 名/goal。cwd 默认 `GET /api/directories`，换目录走现有浏览 API
- [x] 3.4 文件/git/搜索/skills HTTP 支持 cwd 或 sessionId，无 loop 也可列工作区
- [x] 3.5 历史行：图标+标题省略，选中浅底；右侧 blocked+activity。点行切 session。Chat 栏不再叠全量列表
- [x] 3.6 等待态与 Ask 卡同源；历史行 blocked 与消息区 Ask 同时出现
- [x] 3.7 循环详情 Chat 本 change 可不迁；禁止一级「聊天」再写 loop `chat.jsonl`

## 4. Spring wiring

- [x] 4.1 能扫描的生产类型 `@Component`；去掉生产 `@ConditionalOnMissingBean`
- [x] 4.2 `@Bean` 只留 WebSocketConfigurer、localhost customizer、暂时手组装适配器
- [x] 4.3 `DaemonApiTest` `@MockBean`；`WiringTest` `@Primary` Store 仍过

## 5. 观察与再发

- [x] 5.1 skipped Ask 仍 waiting；用户句写入后清除
- [x] 5.2 停后再从 Web 发一句：HTTP resume 同一 sessionId（不是 `loopaide continue`）

## 6. 接线验证

- [x] 6.1 `./mvnw -q test` 覆盖 1.4、2.4、4.3、5.1；`CodingTaskFixturesTest` 能加载 `coding-tasks/tasks.json`
- [x] 6.2 `npm --prefix web test` Chat 相关仍过
- [x] 6.3 手工 UI：左栏 `+ 新对话`，主区左工作区右 Chat；发一句含糊需求逼出 Ask 后历史行右侧阻塞+等待详情；刷新对话与列表仍在
- [x] 6.4 手工/live coding（题从现成测试集抽，见 `src/test/resources/coding-tasks/`，**不要自造题**）：
  - 冒烟：把 `HumanEval/2` 或 `Java/2` 的 `chat` 发给一级 Chat，工作区出现实现文件
  - 正经：再发 `HumanEval/0` 或 `Java/0`；用题里 `test` 断言过一遍（不要把 `canonical_solution` 贴进 prompt）
