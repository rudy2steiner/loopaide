package com.loopaide.workers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds bounded one-line JSON records for Agent process input and output. */
public final class AgentIoLog {
  public static final int MAX_BODY_CHARS = 8192;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private AgentIoLog() {}

  public static String input(
      String requestId,
      String loopId,
      String taskId,
      String kind,
      String mode,
      String sessionId,
      String workerId,
      Path cwd,
      String input) {
    Map<String, Object> row =
        base("agent.input", requestId, loopId, taskId, kind, mode, sessionId, workerId, cwd);
    payload(row, "input", input);
    return json(row);
  }

  public static String output(
      String requestId,
      String loopId,
      String taskId,
      String kind,
      String mode,
      String sessionId,
      String workerId,
      Path cwd,
      Long pid,
      Integer exitCode,
      String status,
      long durationMs,
      String output) {
    Map<String, Object> row =
        base("agent.output", requestId, loopId, taskId, kind, mode, sessionId, workerId, cwd);
    row.put("pid", pid);
    row.put("exitCode", exitCode);
    row.put("status", status);
    row.put("durationMs", durationMs);
    payload(row, "output", output);
    return json(row);
  }

  private static Map<String, Object> base(
      String event,
      String requestId,
      String loopId,
      String taskId,
      String kind,
      String mode,
      String sessionId,
      String workerId,
      Path cwd) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("event", event);
    row.put("requestId", requestId);
    row.put("loopId", loopId);
    row.put("taskId", taskId);
    row.put("kind", kind);
    row.put("mode", mode);
    row.put("sessionId", sessionId);
    row.put("workerId", workerId);
    row.put("cwd", cwd == null ? null : cwd.toAbsolutePath().normalize().toString());
    return row;
  }

  private static void payload(Map<String, Object> row, String name, String body) {
    String text = body == null ? "" : body;
    row.put(name + "Chars", text.length());
    row.put(name, text.substring(0, Math.min(text.length(), MAX_BODY_CHARS)));
    row.put("truncated", text.length() > MAX_BODY_CHARS);
  }

  private static String json(Map<String, Object> row) {
    try {
      return MAPPER.writeValueAsString(row);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("无法序列化 Agent 日志", e);
    }
  }
}
