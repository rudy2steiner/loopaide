package com.loopaide.daemon;

import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.ChatDisplayParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns CLI ndjson into short chat-like events for the Web. */
final class LogTranscript {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int MAX_TEXT = 2000;
  private static final int MAX_EVENTS = 300;

  private LogTranscript() {}

  static List<Map<String, Object>> events(List<String> lines) {
    List<Map<String, Object>> out = new ArrayList<>();
    if (lines == null || lines.isEmpty()) {
      return out;
    }
    int start = Math.max(0, lines.size() - 800);
    for (int i = start; i < lines.size(); i++) {
      Map<String, Object> event = parse(lines.get(i));
      if (event != null) {
        out.add(event);
      }
    }
    if (out.size() > MAX_EVENTS) {
      return out.subList(out.size() - MAX_EVENTS, out.size());
    }
    return out;
  }

  static String activity(List<String> lines) {
    return ChatDisplayParser.activity(lines);
  }

  static List<Map<String, Object>> mainEvents(List<String> chat, List<String> ndjson) {
    return foldAskQuestions(events(chat), events(ndjson));
  }

  static List<Map<String, Object>> foldAskQuestions(
      List<Map<String, Object>> chat, List<Map<String, Object>> live) {
    if (live == null || live.isEmpty()) {
      return chat;
    }
    Set<String> have = new HashSet<>();
    for (Map<String, Object> event : chat) {
      if (askQuestion(event)) {
        have.add(askKey(event));
      }
    }
    String precedingUser = "";
    Map<String, Object> latest = null;
    String latestUser = "";
    for (Map<String, Object> event : live) {
      if ("user".equals(event.get("role"))) {
        precedingUser = String.valueOf(event.getOrDefault("text", "")).trim();
        continue;
      }
      if (!askQuestionCard(event)) {
        continue;
      }
      String key = askKey(event);
      if (have.contains(key)) {
        continue;
      }
      latest = event;
      latestUser = precedingUser;
    }
    if (latest == null) {
      return chat;
    }
    List<Map<String, Object>> out = new ArrayList<>(chat);
    out.add(insertAfterUser(out, latestUser), latest);
    return out;
  }

  private static int insertAfterUser(List<Map<String, Object>> events, String userText) {
    int lastUser = -1;
    int matched = -1;
    String want = normalizeUserText(userText);
    for (int i = 0; i < events.size(); i++) {
      if (!"user".equals(events.get(i).get("role"))) {
        continue;
      }
      lastUser = i;
      String text = normalizeUserText(String.valueOf(events.get(i).getOrDefault("text", "")));
      if (!want.isBlank() && (text.equals(want) || text.endsWith(want) || want.endsWith(text))) {
        matched = i;
      }
    }
    int at = matched >= 0 ? matched + 1 : lastUser >= 0 ? lastUser + 1 : 0;
    while (at < events.size() && askQuestion(events.get(at))) {
      at++;
    }
    return at;
  }

  private static String normalizeUserText(String text) {
    if (text == null) {
      return "";
    }
    return text.trim().replaceFirst("(?s)^mode=(?:chat|ask|plan)\\s*", "").trim();
  }

  private static boolean askQuestionCard(Map<String, Object> event) {
    if (!askQuestion(event)) {
      return false;
    }
    Object questions = event.get("questions");
    return questions instanceof List<?> list && !list.isEmpty();
  }

  private static boolean askQuestion(Map<String, Object> event) {
    if (event == null) {
      return false;
    }
    String tool = String.valueOf(event.getOrDefault("tool", "")).toLowerCase();
    if (tool.contains("askquestion")) {
      return true;
    }
    Object questions = event.get("questions");
    if (questions instanceof List<?> list && !list.isEmpty()) {
      return true;
    }
    String activity = String.valueOf(event.getOrDefault("activity", ""));
    return activity.startsWith("等待用户回答") || activity.startsWith("等待用户确认");
  }

  private static String askKey(Map<String, Object> event) {
    Object callId = event.get("callId");
    if (callId != null && !callId.toString().isBlank()) {
      return "id:" + callId;
    }
    return "q:" + String.valueOf(event.getOrDefault("text", "")).trim();
  }

  private static Map<String, Object> parse(String line) {
    if (line == null || line.isBlank()) {
      return null;
    }
    if (line.charAt(0) != '{') {
      var display = ChatDisplayParser.parse(line);
      return display.map(LogTranscript::fromDisplay).orElse(null);
    }
    var display = ChatDisplayParser.parse(line);
    if (display.isPresent()) {
      return fromDisplay(display.get());
    }
    JsonNode node;
    try {
      node = MAPPER.readTree(line);
    } catch (Exception e) {
      return null;
    }
    String persistedRole = node.path("role").asText("");
    if ("user".equals(persistedRole)
        || "assistant".equals(persistedRole)
        || "tool".equals(persistedRole)
        || "result".equals(persistedRole)) {
      Map<String, Object> row = event(persistedRole, node.path("text").asText(""));
      if (row == null && "tool".equals(persistedRole) && persistedAsk(node)) {
        row = event("tool", persistedAskText(node));
      }
      if (row == null) {
        return null;
      }
      copyText(node, row, "at");
      copyText(node, row, "type");
      copyText(node, row, "tool");
      copyText(node, row, "path");
      copyText(node, row, "callId");
      copyText(node, row, "title");
      copyText(node, row, "activity");
      copyText(node, row, "oldString");
      copyText(node, row, "newString");
      if (node.path("totalLines").canConvertToInt()) {
        row.put("totalLines", node.path("totalLines").asInt());
      }
      if (node.path("startLine").canConvertToInt()) {
        row.put("startLine", node.path("startLine").asInt());
      }
      if (node.path("endLine").canConvertToInt()) {
        row.put("endLine", node.path("endLine").asInt());
      }
      if (node.path("skipped").asBoolean(false)) {
        row.put("skipped", true);
      }
      if (node.path("questions").isArray() && !node.get("questions").isEmpty()) {
        row.put("questions", MAPPER.convertValue(node.get("questions"), List.class));
      }
      return row;
    }
    String type = node.path("type").asText("");
    String subtype = node.path("subtype").asText("");
    if (journalEvent(node)) {
      return null;
    }
    if ("user".equals(type)) {
      String text = contentText(node.path("message"));
      if (harnessPrompt(text)) {
        return null;
      }
      return event("user", text);
    }
    if ("assistant".equals(type)) {
      if (node.hasNonNull("model_call_id")) {
        return null;
      }
      String text = contentText(node.path("message"));
      return text == null ? null : event("assistant", text);
    }
    if ("tool_call".equals(type) && (subtype.isBlank() || "started".equals(subtype))) {
      String name = toolLabel(node);
      return name == null ? null : event("tool", name);
    }
    if ("result".equals(type)) {
      String text = node.path("result").asText("");
      if (text.isBlank()) {
        text = subtype.isBlank() ? "结束" : subtype;
      }
      return event("result", clip(text));
    }
    return null;
  }

  private static boolean journalEvent(JsonNode node) {
    return node.hasNonNull("requestId")
        && node.hasNonNull("event")
        && node.path("role").asText("").isBlank();
  }

  private static Map<String, Object> fromDisplay(ChatDisplayEvent display) {
    if (display.complete() || "retry".equals(display.type())) {
      return null;
    }
    boolean thinking = "thinking".equals(display.type());
    boolean assistant = "assistant".equals(display.type());
    String role = thinking ? "thinking" : assistant ? "assistant" : "tool";
    String text = display.text();
    if (text == null || text.isBlank()) {
      text = display.activity();
    }
    if ((text == null || text.isBlank()) && display.skippedAsk()) {
      text = "提问";
    }
    Map<String, Object> row = event(role, text);
    if (row == null) {
      return null;
    }
    row.putAll(display.toCard());
    row.put("role", role);
    if (text != null && !text.isBlank()) {
      row.put("text", clip(text));
    }
    return row;
  }

  private static boolean persistedAsk(JsonNode node) {
    String tool = node.path("tool").asText("");
    if (tool.toLowerCase().contains("askquestion")) {
      return true;
    }
    return node.path("questions").isArray() && !node.path("questions").isEmpty();
  }

  private static String persistedAskText(JsonNode node) {
    String text = node.path("text").asText("");
    if (!text.isBlank()) {
      return text;
    }
    String activity = node.path("activity").asText("");
    if (!activity.isBlank()) {
      return activity.replaceFirst("^等待用户(?:回答|确认)：?", "");
    }
    if (node.path("questions").isArray() && node.path("questions").size() > 0) {
      String prompt = node.path("questions").get(0).path("prompt").asText("");
      if (!prompt.isBlank()) {
        return prompt;
      }
    }
    return "提问";
  }

  private static Map<String, Object> event(String role, String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("role", role);
    row.put("text", clip(text));
    return row;
  }

  private static void copyText(JsonNode source, Map<String, Object> target, String key) {
    String value = source.path(key).asText("");
    if (!value.isBlank()) {
      target.put(key, value);
    }
  }

  private static String contentText(JsonNode message) {
    JsonNode content = message.path("content");
    if (content.isArray()) {
      StringBuilder sb = new StringBuilder();
      for (JsonNode part : content) {
        String t = part.path("text").asText("");
        if (!t.isBlank()) {
          if (sb.length() > 0) {
            sb.append('\n');
          }
          sb.append(t);
        }
      }
      return sb.length() == 0 ? null : sb.toString();
    }
    String direct = message.path("text").asText("");
    return direct.isBlank() ? null : direct;
  }

  private static String toolLabel(JsonNode node) {
    JsonNode call = node.get("tool_call");
    if (call == null || !call.isObject()) {
      return "工具";
    }
    var fields = call.fields();
    while (fields.hasNext()) {
      var entry = fields.next();
      JsonNode body = entry.getValue();
      if (!body.isObject()) {
        continue;
      }
      JsonNode args = body.path("args");
      String description = firstText(args, "description", "toolName", "name", "command");
      if (description != null) {
        return description;
      }
      String key = entry.getKey();
      if (key.endsWith("ToolCall")) {
        return key.substring(0, key.length() - "ToolCall".length());
      }
    }
    return "工具";
  }

  private static String firstText(JsonNode node, String... keys) {
    for (String key : keys) {
      String v = node.path(key).asText("");
      if (!v.isBlank()) {
        return v;
      }
    }
    return null;
  }

  private static boolean harnessPrompt(String text) {
    if (text == null || text.isBlank()) {
      return true;
    }
    return text.contains("你是 loopaide 的主 agent")
        || text.contains("你是 Loop Aide 的主 agent")
        || text.contains("loop-spec skill")
        || text.contains("只做判断，不要实现业务代码");
  }

  private static String clip(String text) {
    String t = text.trim();
    if (t.length() <= MAX_TEXT) {
      return t;
    }
    return t.substring(0, MAX_TEXT) + "…";
  }
}
