# qodercli SDK 式链路结论与改造方案

> 记录 qodercli 流式机制的研究结论与 loopaide 改造方案。
> qodercli 版本：1.1.26　协议版本：1.2.0

---

## 1. 问题

loopaide 集成 qodercli 的两个问题：

1. **响应慢**：每次发消息要等较长时间才有输出。
2. **每发消息都 `system/init`**：首次和 resume 都触发。

## 2. 结论

### 2.1 根因

`qodercli -p --output-format stream-json` 是**每调用一进程**的一次性模式。每次调用都要：

1. bun 运行时启动；
2. 加载配置（hooks / MCP / security）；
3. 跑 SessionStart hooks（2 个：`qoder-cli-hook.sh`、`Initializing Qoder Security`）；
4. 连接 MCP server（`agent-chrome-mcp` 启动即连）；
5. 发出超大 `system/init`（50+ 工具、3 个 MCP、40+ skills）；
6. 之后才发模型请求。

loopaide 每轮都走完整流程 → **每轮都有 init + hooks + 启动开销**。

### 2.2 关键发现

- **增量流是 qodercli 原生能力**，但默认关闭，且是**隐藏参数** `--include-partial-messages`（`--help` 不显示）。
- SDK（`@qoder-ai/qoder-agent-sdk`）的 `includePartialMessages: true` **只是往命令行加这个参数**。
- 开启后输出 Anthropic 风格 `stream_event`：`message_start / content_block_start / content_block_delta / content_block_stop / message_delta / message_stop`。
- `content_block_delta` 的 `delta.type` 三种：`text_delta`（正文增量）、`thinking_delta`（推理增量）、`input_json_delta`（工具参数增量）。

### 2.3 持久链路验证结果

用 `-p --input-format stream-json --output-format stream-json` + initialize 握手：

- ✅ initialize 只握手一次（control_response 一次）
- ✅ 进程只启动一次、全程存活
- ✅ hooks 只跑一次（首轮）
- ✅ 增量流正常（text_delta / thinking_delta）
- ⚠️ `system/init` 每轮重发——**是协议信号**，hooks 不重跑、进程不重启，不代表真实重初始化
- 预热后每轮首 text ~2s（主要是模型 TTFT），其余是模型耗时

持久链路把「进程启动 + hooks + 大 init payload」从每轮支付变成**一次性支付**；模型 API 耗时仍是每轮大头（波动大，与链路无关）。

---

## 3. 持久链路正确用法

### 3.1 启动

```bash
qodercli -p \
  --input-format stream-json \
  --output-format stream-json \
  --include-partial-messages \
  --permission-mode bypass_permissions \
  -w <cwd> [-m <model>]
```

**必须带 `-p`**：不带时 `initialize` 控制请求会被拒绝（进程直接退出）。

### 3.2 initialize 握手（一次性）

```json
{"type":"control_request","request_id":"init-1","request":{
  "type":"initialize",
  "supportsCatalogReadyInitialize":true,
  "initializeTimeoutMs":30000
}}
```

收到 `control_response` 即握手完成。

### 3.3 每轮用户消息

```json
{"type":"user","message":{"role":"user","content":[{"type":"text","text":"..."}]}}
```

### 3.4 事件格式

增量：

```json
{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"..."}}}
{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"..."}}}
```

终态：

```json
{"type":"result","subtype":"success","duration_ms":...,"result":"..."}
```

---

## 4. loopaide 改造方案

### 阶段 1：先拿增量流（小改）

1. `QoderCliSubAgent.printArgv` 增加 `--include-partial-messages`。
2. `ChatDisplayParser` 解析 `stream_event`：
   - `content_block_delta` + `delta.type=text_delta` → `ChatDisplayEvent("assistant", ...)` 增量
   - `delta.type=thinking_delta` → `ChatDisplayEvent("thinking", ...)` 增量
   - `delta.type=input_json_delta` → 可先忽略

效果：打字机效果 + 实时 thinking；但每消息仍新进程（启动开销还在）。

### 阶段 2：持久链路（治本）

1. **新增 `QoderCliSession`**（常驻进程管理器）：启动参数见 §3.1、握手见 §3.2、发消息见 §3.3、事件读取循环、空闲超时关闭、进程崩溃后按 `-r <session_id>` 或回放重建。
2. **`QoderCliSubAgent`**：`spawn()` 创建/复用 session；`resume()` 向已有 session 发消息。
3. **`SessionChatRunner`**：对 `qodercli` kind 走持久会话路径，cursor/codex 保持现状。
4. **`CliMainSupport`**（qodercli 作主 agent 时）：同样改持久会话。

### 协议注意事项

| 点 | 处理 |
|---|---|
| `system/init` 每轮重发 | 幂等：已绑定 session_id 就忽略 |
| hooks 只首轮 | 自动如此 |
| 并发 | qodercli 单线程 agent loop，**一个 session 同时只能跑一个 turn**，需串行队列 |
| 资源 | 每会话一个常驻进程，需空闲超时回收 |

---

## 5. 命令速查

```bash
# 一次性（现状，无增量流）
qodercli -p --output-format stream-json --permission-mode bypass_permissions -w <cwd> -- "<prompt>"

# 一次性 + 增量流（阶段1）
qodercli -p --output-format stream-json --include-partial-messages --permission-mode bypass_permissions -w <cwd> -- "<prompt>"

# 持久 SDK 式（阶段2，推荐）
qodercli -p --input-format stream-json --output-format stream-json --include-partial-messages \
  --permission-mode bypass_permissions -w <cwd>
# stdin 先发 initialize，之后每轮发 {"type":"user",...} JSON 行
```

## 6. 参考链接

- SDK Quick Start: https://docs.qoder.com/cli/sdk/quick-start
- SDK Streaming Output: https://docs.qoder.com/cli/sdk/streaming-output
- SDK Input Modes: https://docs.qoder.com/cli/sdk/input-modes
- SDK How it works: https://docs.qoder.com/cli/sdk/how-it-works
- 全部文档索引: https://docs.qoder.com/llms.txt
- SDK 包: `@qoder-ai/qoder-agent-sdk`（npm，1.0.24）
