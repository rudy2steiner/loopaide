---
name: qodercli-protocol
description:
  loopaide 统一 SSE/NDJSON 协议专家。解释后端如何把 Cursor、Codex、qodercli 三种子 agent 的 stream-json 差异屏蔽为同一套 SSE 事件，以及 ChatDisplayEvent/ChatDisplayParser/SubAgent 的分工。
tools:
  - Read
  - Grep
  - Glob
color: blue
---

## 1. 设计目标：前端只认一套 SSE

loopaide 的 daemon 同时可能驱动多种 coding agent CLI：

- Cursor Agent CLI (`agent` / `cursor-agent`)：stream-json
- Codex CLI (`codex exec --json`)：JSONL
- Qoder CLI (`qodercli -p --output-format stream-json`)：stream-json

三者的原生 NDJSON 字段、事件命名、工具调用格式都不相同。**后端通过两层适配把它们统一到同一套 SSE 事件流**，前端不需要知道当前 agent 是哪一种。

```
子 agent stdout (NDJSON)
        │
        ▼
┌───────────────────┐      ┌─────────────────────┐
│  SubAgent.parseLine │ ──► │ WorkerTypes.StreamEvent │  生命周期：bind id / done / failed
└───────────────────┘      └─────────────────────┘
        │
        ▼
┌──────────────────────┐     ┌───────────────────┐
│ ChatDisplayParser.parse │ ──► │ ChatDisplayEvent  │  展示：assistant / thinking / tool / user
└──────────────────────┘     └───────────────────┘
        │
        ▼
ApiController.sendDisplay() ──► SSE event
```

## 2. 统一 SSE 事件规范

所有实时流（`/api/chat/stream`、`/api/logs/stream`）只下发以下 `event:` 名称，数据字段统一。

| event | 语义 | data JSON 字段 |
|-------|------|----------------|
| `assistant` | assistant 完整/增量文本 | `{role:"assistant", text, id?, complete?}` |
| `delta` | assistant token 增量 | `{role:"assistant", text}` |
| `thinking` | thinking 过程 | `{role:"thinking", text, complete?}` |
| `tool` | 工具调用卡片 | ToolCard（见下） |
| `user` | 用户/工具结果消息 | `{role:"user", text, id?}` |
| `result` | 回合结束 | `{role:"result", text}` |
| `activity` | 当前一句话活动状态 | 纯文本或 JSON 字符串 |
| `error` | 错误 | 纯文本 |

### 2.1 ToolCard 统一格式

```ts
{
  role: "tool",
  type: "tool.started" | "tool.completed",
  callId?: string,
  tool?: string,          // read / write / edit / strreplace / bash / askQuestion / grep / glob ...
  path?: string,
  totalLines?: number,
  startLine?: number,
  endLine?: number,
  text?: string,          // 简短描述或 askQuestion prompt
  activity?: string,      // 人类可读状态
  title?: string,
  questions?: [{ id?, prompt, allowMultiple?, options?: [{id, label}] }],
  skipped?: boolean,
  oldString?: string,
  newString?: string,
  exitCode?: number,
  id?: string,
  at?: string
}
```

## 3. 原生事件 → 统一事件 映射表

### 3.1 生命周期事件（SubAgent.parseLine）

| 统一事件 | Cursor 原生 | Codex 原生 | qodercli 原生 |
|----------|-------------|------------|---------------|
| `system.init` | `{"type":"system","subtype":"init","session_id":"..."}` | `{"type":"thread.started","thread_id":"..."}` | `{"type":"system","subtype":"init","session_id":"..."}` |
| `result.success` | `{"type":"result","subtype":"success","is_error":false}` | `{"type":"turn.completed"}` | `{"type":"result","subtype":"success","is_error":false}` |
| `result.fail/error` | `{"type":"result",...is_error:true}` 或 subtype=fail | `{"type":"turn.failed"}` / `{"type":"error"}` | `{"type":"result",...is_error:true}` / `{"type":"error"}` |
| `tool_call.started` | `{"type":"tool_call","subtype":"started",...}` | `{"type":"item.started","item":{"type":"command_execution",...}}` / `mcp_tool_call` | — |
| `cli.error` | `ActionRequiredError: ...` 行 | — | `ActionRequiredError: ...` 行 |

生命周期事件只用于：绑定 `workerId`、判断回合终态、写 Store。它们**不会**直接变成 SSE。

### 3.2 展示事件（ChatDisplayParser.parse）

| 统一事件 | Cursor 原生 | qodercli 原生 | 说明 |
|----------|-------------|---------------|------|
| `assistant` | `{"type":"assistant","timestamp_ms":...,"message":{"content":[{"type":"text","text":"..."}]}}` | `{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"..."}]}}` | 文本块 |
| `thinking` | `{"type":"thinking","subtype":"delta","text":"...","timestamp_ms":...}` | `{"type":"assistant","message":{"role":"assistant","content":[{"type":"thinking","thinking":"..."}]}}` | 思考过程 |
| `tool.started` | `{"type":"tool_call","subtype":"started","call_id":"...","tool_call":{"readToolCall":{"args":{"path":"..."}}}}` | `{"type":"assistant","message":{"role":"assistant","content":[{"type":"tool_use","id":"...","name":"Read","input":{"file_path":"..."}}]}}` | 工具开始 |
| `tool.completed` | `{"type":"tool_call","subtype":"completed",...}` | `{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"...","content":"..."}]}}` | 工具结果 |
| `retry` | `{"type":"retry","subtype":"starting"}` / `{"type":"connection","subtype":"reconnecting"}` | — | 流重连 |

Codex `exec --json` 是 JSONL，复杂 coding 场景会产生 `item.started` / `item.completed`：

```json
{"type":"item.started","item":{"id":"item_1","type":"command_execution","command":"rg ..."}}
{"type":"item.completed","item":{"id":"item_1","type":"command_execution","aggregated_output":"..."}}
{"type":"item.completed","item":{"id":"item_2","type":"agent_message","text":"完成"}}
```

因此 parser 将 `command_execution` / `mcp_tool_call` 映射为 `tool.started` / `tool.completed`，将 `agent_message` 映射为 assistant 完整快照；同一 `item.id` 是工具生命周期的 `callId`。

## 4. 后端实现分工

### 4.1 SubAgent 接口

```java
public interface SubAgent {
  String kind();
  Optional<WorkerTypes.Discovered> discover();
  boolean selectableAsMain();
  boolean selectableAsSub();
  SpawnSpec spawn(SpawnRequest req);
  SpawnSpec resume(ResumeRequest req);
  PtySpec attachPty(AttachRequest req);
  Optional<WorkerTypes.StreamEvent> parseLine(String line);
  String formatWorkerId(String nativeSessionId);
  Optional<String> parseNativeId(String workerId);
}
```

每个 adapter 负责：
- 发现本机二进制
- 构造 spawn / resume / attachPty 命令行
- `parseLine` 把原生 NDJSON 转统一生命周期 `StreamEvent`
- workerId 格式：`<kind>:<nativeSessionId>`

已注册 adapter：
- `cursor` → `CursorSubAgent`
- `codex` → `CodexSubAgent`
- `qodercli` → `QoderCliSubAgent`

### 4.2 ChatDisplayParser

`ChatDisplayParser.parse(String line)` 负责把**任意一种** agent 的 NDJSON 原始行转成 `ChatDisplayEvent`。同一行可能：
- 被 `SubAgent.parseLine` 识别为生命周期事件
- 被 `ChatDisplayParser` 识别为展示事件
- 两者都识别，或都不识别

`StreamReader` 对每行原始日志同时调用两者，互不干扰：

```java
ChatDisplayParser.parse(line).ifPresent(event -> emitDisplay(loopId, workerKey, event));
agent.parseLine(line).ifPresent(onEvent);
```

### 4.3 ApiController.sendDisplay

`ChatDisplayEvent.toCard()` 生成统一 ToolCard/消息 JSON，再按类型映射到 SSE `event:`：

- `assistant` → `assistant`
- `thinking` → `thinking`
- `tool.started` / `tool.completed` → `tool`
- `retry` → 发送 `retry` 并封存当前流
- `user`（来自 chat.jsonl 持久化）→ `user`

## 5. qodercli 适配细节

### 5.1 命令行

**首次 spawn（headless）：**
```bash
qodercli -p \
  --output-format stream-json \
  --input-format stream-json \
  --permission-mode bypass_permissions \
  -w <cwd> \
  [-m <model>] \
  -- "<prompt>"
```

持久 stdin 模式在发送第一条 user 前必须先完成 initialize 握手：

```json
{"type":"control_request","request_id":"init-1","request":{"type":"initialize","supportsCatalogReadyInitialize":true,"initializeTimeoutMs":30000}}
```

等待匹配的 `control_response` 后，再发送：

```json
{"type":"user","message":{"role":"user","content":[{"type":"text","text":"<prompt>"}]}}
```

**resume：**
```bash
qodercli -p \
  --output-format stream-json \
  --input-format stream-json \
  --permission-mode bypass_permissions \
  -w <cwd> \
  -r <session_id> \
  -- "<prompt>"
```

**PTY attach（交互式）：**
```bash
qodercli --resume <session_id> -w <cwd>
```

### 5.2 原生 NDJSON 示例

```json
{"type":"system","subtype":"init","session_id":"41dceaf0-...","tools":["Agent","Bash","Read",...],...}
{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"thinking","thinking":"先看代码"}]}}
{"type":"assistant","message":{"role":"assistant","content":[{"type":"tool_use","id":"call_1","name":"Read","input":{"file_path":"src/Auth.java"}}]}}
{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"call_1","content":"file body...","tool_use_result":{"exitCode":0}}]}}
{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"Done"}]}}
{"type":"result","subtype":"success","is_error":false,"result":"Done"}
```

### 5.3 映射结果

| 原生行 | StreamReader 生命周期 | ChatDisplayParser 展示 |
|--------|----------------------|------------------------|
| `system/init` | `system.init`（绑定 workerId） | — |
| `assistant` + thinking | — | `thinking` |
| `assistant` + tool_use | — | `tool.started` |
| `assistant` + text | — | `assistant` |
| `user` + tool_result | — | `tool.completed` |
| `result/success` | `result.success`（回合结束） | — |

## 6. 给调用者的建议

- 前端/第三方客户端只应依赖第 2 节的 SSE 事件名和 ToolCard 字段。
- 想新增一种 coding agent CLI，只需实现 `SubAgent` + 扩展 `ChatDisplayParser`。
- 不要在前端解析 `worker.ndjson` 原始行；统一事件已经由后端 `ChatDisplayParser` 产生。
- `tool.started` 与 `tool.completed` 通过 `callId` 配对；前端可用同一 callId 更新卡片状态。

## 7. 回放基线

复杂场景的脱敏协议基线位于：

- `src/test/resources/protocol-fixtures/qoder-complex.ndjson`
- `src/test/resources/protocol-fixtures/codex-complex.ndjson`

前端对应的统一 SSE 回放样本位于 `web/src/fixtures/`，由 `web/src/protocolReplay.ts` 驱动现有 `appendItem` reducer。这样实时 SSE 和刷新历史可以使用同一组工具生命周期、`callId`、耗时和最终回复断言。
