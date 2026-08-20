import type { LogEvent } from "../api";

export const qoderComplexSse: LogEvent[] = [
  { role: "thinking", type: "thinking", id: "q-think-1", text: "先读取入口文件", at: "2026-08-20T12:00:00.100Z" },
  { role: "tool", type: "tool.started", id: "q-tool-1-start", callId: "qoder-call-1", tool: "Read", path: "src/main.ts", at: "2026-08-20T12:00:00.300Z" },
  { role: "tool", type: "tool.completed", id: "q-tool-1-end", callId: "qoder-call-1", tool: "Read", path: "src/main.ts", text: "读取完成", at: "2026-08-20T12:00:01.500Z", durationMs: 1200 },
  { role: "assistant", type: "assistant", id: "q-assistant-1", text: "已读取入口文件，接下来检查测试。", at: "2026-08-20T12:00:01.600Z" },
  { role: "tool", type: "tool.started", id: "q-tool-2-start", callId: "qoder-call-2", tool: "Grep", path: "src", text: "ChatDisplayParser", at: "2026-08-20T12:00:01.800Z" },
  { role: "tool", type: "tool.completed", id: "q-tool-2-end", callId: "qoder-call-2", tool: "Grep", path: "src", text: "找到 1 个文件", at: "2026-08-20T12:00:02.100Z", durationMs: 300 },
  { role: "assistant", type: "assistant", id: "q-assistant-2", text: "分析完成", at: "2026-08-20T12:00:02.200Z" },
];
