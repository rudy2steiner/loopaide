package com.loopaide.workers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.store.Store;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Append-only session event journal used for recovery, separate from service logs. */
public final class SessionJournal {
  public static final String MAIN = "main";
  public static final int MAX_REPLAY_CHARS = 8192;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final Store store;

  public SessionJournal(Store store) {
    this.store = store;
  }

  public void input(
      String loopId,
      String taskId,
      String requestId,
      String mode,
      String sessionId,
      String input) {
    Map<String, Object> row = base("input", loopId, taskId, requestId, mode, sessionId);
    payload(row, "input", input);
    write(loopId, taskId, row);
  }

  public void process(
      String loopId, String taskId, String requestId, String mode, String sessionId, Long pid) {
    Map<String, Object> row = base("process", loopId, taskId, requestId, mode, sessionId);
    row.put("pid", pid);
    write(loopId, taskId, row);
  }

  public void stream(
      String loopId,
      String taskId,
      String requestId,
      String mode,
      String sessionId,
      WorkerTypes.StreamEvent event) {
    if (event == null) {
      return;
    }
    String sid =
        event.nativeSessionId() != null && !event.nativeSessionId().isBlank()
            ? event.nativeSessionId()
            : sessionId;
    Map<String, Object> row = base(classify(event), loopId, taskId, requestId, mode, sid);
    row.put("type", event.type());
    row.put("terminalSuccess", event.terminalSuccess());
    row.put("terminalFailure", event.terminalFailure());
    payload(row, "text", event.text());
    write(loopId, taskId, row);
  }

  public void terminal(
      String loopId,
      String taskId,
      String requestId,
      String mode,
      String sessionId,
      Integer exitCode,
      String status) {
    Map<String, Object> row = base("terminal", loopId, taskId, requestId, mode, sessionId);
    row.put("exitCode", exitCode);
    row.put("status", status);
    write(loopId, taskId, row);
  }

  public boolean hasAssistantOrTool(String loopId, String taskId) {
    for (String line : store.readEvents(loopId, taskId)) {
      String event = eventName(line);
      if ("assistant".equals(event) || "tool".equals(event)) {
        return true;
      }
    }
    return false;
  }

  public String transcript(String loopId, String taskId) {
    StringBuilder sb = new StringBuilder();
    for (String line : store.readEvents(loopId, taskId)) {
      JsonNode node = parse(line);
      String event = node.path("event").asText("");
      String body =
          switch (event) {
            case "input" -> node.path("input").asText("");
            case "assistant", "tool" -> node.path("text").asText("");
            default -> "";
          };
      if (body.isBlank()) {
        continue;
      }
      if (!sb.isEmpty()) {
        sb.append('\n');
      }
      sb.append(event).append(": ").append(body);
      if (sb.length() >= MAX_REPLAY_CHARS) {
        return sb.substring(0, MAX_REPLAY_CHARS);
      }
    }
    return sb.toString();
  }

  static String classify(WorkerTypes.StreamEvent event) {
    String type = event.type() == null ? "" : event.type();
    if (type.contains("tool")) {
      return "tool";
    }
    if (event.text() != null && !event.text().isBlank()) {
      return "assistant";
    }
    if (event.terminalSuccess() || event.terminalFailure()) {
      return "terminal";
    }
    return "process";
  }

  private void write(String loopId, String taskId, Map<String, Object> row) {
    if (store == null || loopId == null || loopId.isBlank()) {
      return;
    }
    try {
      store.appendEvent(loopId, taskId, MAPPER.writeValueAsString(row));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("无法序列化 session 事件", e);
    }
  }

  private static Map<String, Object> base(
      String event, String loopId, String taskId, String requestId, String mode, String sessionId) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("event", event);
    row.put("requestId", requestId);
    row.put("loopId", loopId);
    row.put("taskId", taskId);
    row.put("mode", mode);
    row.put("sessionId", sessionId);
    row.put("timestamp", Instant.now().toString());
    return row;
  }

  private static void payload(Map<String, Object> row, String name, String body) {
    String text = body == null ? "" : body;
    row.put(name + "Chars", text.length());
    row.put(name, text.substring(0, Math.min(text.length(), MAX_REPLAY_CHARS)));
    row.put("truncated", text.length() > MAX_REPLAY_CHARS);
  }

  private static String eventName(String line) {
    return parse(line).path("event").asText("");
  }

  private static JsonNode parse(String line) {
    try {
      return MAPPER.readTree(line == null || line.isBlank() ? "{}" : line);
    } catch (JsonProcessingException e) {
      return MAPPER.createObjectNode();
    }
  }
}
