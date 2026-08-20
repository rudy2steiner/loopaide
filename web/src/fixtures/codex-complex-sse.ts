import type { LogEvent } from "../api";

export const codexComplexSse: LogEvent[] = [
  { role: "tool", type: "tool.started", id: "c-tool-1-start", callId: "codex-call-1", tool: "Bash", text: "rg -n ChatDisplayParser src", at: "2026-08-20T12:10:00.000Z" },
  { role: "tool", type: "tool.completed", id: "c-tool-1-end", callId: "codex-call-1", tool: "Bash", text: "找到 1 个文件", at: "2026-08-20T12:10:01.200Z", durationMs: 1200 },
  { role: "tool", type: "tool.started", id: "c-tool-2-start", callId: "codex-call-2", tool: "Bash", text: "sed -n '1,120p' web/src/ChatUi.tsx", at: "2026-08-20T12:10:01.300Z" },
  { role: "tool", type: "tool.completed", id: "c-tool-2-end", callId: "codex-call-2", tool: "Bash", text: "读取完成", at: "2026-08-20T12:10:02.000Z", durationMs: 700 },
  { role: "assistant", type: "assistant", id: "c-message-1", text: "我先加载工作区信息。", at: "2026-08-20T12:10:02.100Z" },
  { role: "assistant", type: "assistant", id: "c-message-2", text: "已完成协议链路分析。", at: "2026-08-20T12:10:02.300Z" },
];
