package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Parses Cursor stream-json lines into Chat UI deltas and tool cards. Does not score tasks. */
public final class ChatDisplayParser {
  private static final int SNIPPET = 200;

  private ChatDisplayParser() {}

  public static Optional<ChatDisplayEvent> parse(String line) {
    Optional<ChatDisplayEvent> parsed = Json.object(line).flatMap(ChatDisplayParser::parse);
    if (parsed.isPresent()) {
      return parsed;
    }
    return CliStderr.message(line)
        .map(msg -> new ChatDisplayEvent("assistant", null, null, null, null, msg));
  }

  public static String activity(Iterable<String> lines) {
    if (lines == null) {
      return "";
    }
    String last = "";
    String lastNonWaiting = "";
    boolean awaitingReply = false;
    for (String line : lines) {
      if (userTurn(line)) {
        if (awaitingReply) {
          last = lastNonWaiting;
          awaitingReply = false;
        }
        continue;
      }
      Optional<String> persisted = persistedChatActivity(line);
      if (persisted.isPresent()) {
        String activity = persisted.get();
        if (waitingActivity(activity)) {
          awaitingReply = true;
          last = normalizeWaiting(activity);
        } else if (!awaitingReply && !activity.isBlank()) {
          last = activity;
          lastNonWaiting = activity;
        }
        continue;
      }
      Optional<ChatDisplayEvent> event = parse(line);
      if (event.isEmpty() || "assistant".equals(event.get().type())) {
        continue;
      }
      if (event.get().skippedAsk()) {
        continue;
      }
      String activity = event.get().activity();
      if (waitingActivity(activity)) {
        awaitingReply = true;
        last = normalizeWaiting(activity);
        continue;
      }
      if (awaitingReply) {
        continue;
      }
      if (activity != null && !activity.isBlank()) {
        last = activity;
        lastNonWaiting = activity;
      }
    }
    return last;
  }

  private static String normalizeWaiting(String activity) {
    if (activity.startsWith("等待用户确认")) {
      return "等待用户回答" + activity.substring("等待用户确认".length());
    }
    return activity;
  }

  private static Optional<String> persistedChatActivity(String line) {
    return Json.object(line)
        .filter(node -> "tool".equals(node.path("role").asText("")))
        .map(ChatDisplayParser::chatToolActivity);
  }

  private static String chatToolActivity(JsonNode node) {
    String activity = node.path("activity").asText("");
    if (!activity.isBlank()) {
      return activity;
    }
    String tool = node.path("tool").asText("");
    boolean ask =
        tool.toLowerCase().contains("askquestion")
            || (node.path("questions").isArray() && node.path("questions").size() > 0);
    if (!ask) {
      return "";
    }
    String prompt = node.path("text").asText("").trim();
    if (prompt.isEmpty() && node.path("questions").isArray() && node.path("questions").size() > 0) {
      prompt = node.path("questions").get(0).path("prompt").asText("").trim();
    }
    if (prompt.isEmpty()) {
      return "等待用户回答";
    }
    String one = prompt.replace('\n', ' ');
    return "等待用户回答：" + (one.length() > 40 ? one.substring(0, 40) + "…" : one);
  }

  private static boolean waitingActivity(String activity) {
    return activity != null
        && (activity.startsWith("等待用户回答") || activity.startsWith("等待用户确认"));
  }

  private static boolean userTurn(String line) {
    return Json.object(line)
        .filter(
            node ->
                "user".equals(node.path("type").asText(""))
                    || "user".equals(node.path("role").asText("")))
        .isPresent();
  }

  private static Optional<ChatDisplayEvent> parse(JsonNode node) {
    String type = node.path("type").asText("");
    if ("assistant".equals(type)) {
      return assistantDelta(node);
    }
    if ("retry".equals(type) || ("connection".equals(type) && "reconnecting".equals(node.path("subtype").asText("")))) {
      return Optional.of(new ChatDisplayEvent("retry", null, null, null, null, null));
    }
    if ("tool_call".equals(type)) {
      return toolCard(node);
    }
    if ("interaction_query".equals(type)) {
      return interactionQuery(node);
    }
    return Optional.empty();
  }

  private static Optional<ChatDisplayEvent> assistantDelta(JsonNode node) {
    if (!node.hasNonNull("timestamp_ms")) {
      return Optional.empty();
    }
    String text = contentText(node.path("message"));
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    boolean complete = Json.field(node, "model_call_id") != null;
    if (!complete) {
      return Optional.of(new ChatDisplayEvent("assistant", null, null, null, null, text));
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("complete", true);
    return Optional.of(new ChatDisplayEvent("assistant", null, null, null, null, text, extra));
  }

  private static Optional<ChatDisplayEvent> toolCard(JsonNode node) {
    String subtype = node.path("subtype").asText("");
    String type = "completed".equals(subtype) ? "tool.completed" : "tool.started";
    String callId = Json.field(node, "call_id");
    JsonNode call = node.path("tool_call");
    String tool = null;
    String path = null;
    Integer totalLines = null;
    String text = null;
    Map<String, Object> extra = null;
    if (call.isObject()) {
      var fields = call.fields();
      while (fields.hasNext()) {
        var entry = fields.next();
        JsonNode body = entry.getValue();
        if (!body.isObject()) {
          continue;
        }
        tool = toolName(entry.getKey());
        JsonNode args = body.path("args");
        path = firstText(args, "path", "file_path", "target");
        if (path == null) {
          path = firstText(body, "path", "file_path");
        }
        totalLines = totalLines(body, tool);
        text = cardText(tool, args, body);
        if (askQuestionTool(tool)) {
          String prompt = firstQuestionPrompt(args);
          if (prompt != null) {
            text = prompt;
          }
        }
        extra = askQuestionExtra(tool, args, body);
        break;
      }
    }
    return Optional.of(new ChatDisplayEvent(type, callId, tool, path, totalLines, text, extra));
  }

  private static String toolName(String key) {
    if (key.endsWith("ToolCall") && key.length() > "ToolCall".length()) {
      return key.substring(0, key.length() - "ToolCall".length());
    }
    return key;
  }

  private static Integer totalLines(JsonNode body, String tool) {
    JsonNode success = body.path("result").path("success");
    if (success.path("totalLines").isNumber()) {
      return success.get("totalLines").asInt();
    }
    JsonNode result = body.path("result");
    if (result.path("totalLines").isNumber()) {
      return result.get("totalLines").asInt();
    }
    if (body.path("totalLines").isNumber()) {
      return body.get("totalLines").asInt();
    }
    if (exploreName(tool)) {
      Integer files = fileCount(success);
      if (files == null) {
        files = fileCount(result);
      }
      return files;
    }
    return null;
  }

  private static Integer fileCount(JsonNode node) {
    if (node == null || !node.isObject()) {
      return null;
    }
    for (String key : new String[] {"totalFiles", "numFiles", "fileCount", "count"}) {
      if (node.path(key).isNumber()) {
        return node.get(key).asInt();
      }
    }
    if (node.path("files").isArray()) {
      return node.get("files").size();
    }
    JsonNode wr = node.path("workspaceResults");
    if (wr.isObject() && wr.size() > 0) {
      return wr.size();
    }
    return null;
  }

  private static String cardText(String tool, JsonNode args, JsonNode body) {
    if (fileBodyTool(tool)) {
      return null;
    }
    if (todoTool(tool)) {
      return todoSummary(args);
    }
    String description = firstText(args, "description", "toolName", "name", "command", "pattern", "query");
    Integer exit = exitCode(body);
    String snippet = clip(firstText(body.path("result").path("success"), "stdout", "output", "content"));
    if (snippet == null) {
      snippet = clip(firstText(body.path("result"), "stdout", "output"));
    }
    if (exit != null) {
      String base = description == null ? "exit " + exit : description + " · exit " + exit;
      return snippet == null ? base : base + "\n" + snippet;
    }
    return description;
  }

  private static boolean todoTool(String tool) {
    return tool != null && tool.toLowerCase().contains("todo");
  }

  private static String todoSummary(JsonNode args) {
    JsonNode todos = args.path("todos");
    if (!todos.isArray() || todos.isEmpty()) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    for (JsonNode todo : todos) {
      String content = todo.path("content").asText("");
      String status = todo.path("status").asText("");
      if (content.isBlank()) continue;
      if (sb.length() > 0) sb.append(" · ");
      if (!status.isBlank()) {
        String icon = switch (status) {
          case "completed" -> "✓";
          case "in_progress" -> "→";
          case "cancelled" -> "✗";
          default -> "○";
        };
        sb.append(icon).append(' ');
      }
      sb.append(content.length() > 50 ? content.substring(0, 50) + "…" : content);
    }
    return sb.length() == 0 ? null : clip(sb.toString());
  }

  private static Optional<ChatDisplayEvent> interactionQuery(JsonNode node) {
    String queryType = node.path("query_type").asText("").toLowerCase();
    if (!queryType.contains("askquestion")) {
      return Optional.empty();
    }
    String subtype = node.path("subtype").asText("");
    if ("request".equals(subtype)) {
      JsonNode ask = node.path("query").path("askQuestionInteractionQuery");
      String prompt = firstQuestionPrompt(ask.path("args"));
      String callId = firstText(ask, "toolCallId");
      return Optional.of(
          new ChatDisplayEvent(
              "tool.started",
              callId,
              "askQuestion",
              null,
              null,
              prompt,
              askQuestionExtra("askQuestion", ask.path("args"), null)));
    }
    if ("response".equals(subtype)) {
      JsonNode response = node.path("response").path("askQuestionInteractionResponse");
      Map<String, Object> extra = new LinkedHashMap<>();
      extra.put("skipped", skippedQuestion(response) || skippedQuestion(response.path("result")));
      String callId = firstText(response, "toolCallId");
      if (callId == null) {
        callId = firstText(node.path("query").path("askQuestionInteractionQuery"), "toolCallId");
      }
      return Optional.of(new ChatDisplayEvent("tool.completed", callId, "askQuestion", null, null, null, extra));
    }
    return Optional.empty();
  }

  private static String firstQuestionPrompt(JsonNode args) {
    JsonNode questions = args.path("questions");
    if (!questions.isArray()) {
      return null;
    }
    for (JsonNode question : questions) {
      String prompt = firstText(question, "prompt", "title", "text");
      if (prompt != null) {
        return prompt;
      }
    }
    return firstText(args, "title", "prompt");
  }

  private static Map<String, Object> askQuestionExtra(String tool, JsonNode args, JsonNode body) {
    if (!askQuestionTool(tool)) {
      return null;
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    String title = firstText(args, "title");
    if (title != null) {
      extra.put("title", title);
    }
    List<Map<String, Object>> questions = parseQuestions(args);
    if (!questions.isEmpty()) {
      extra.put("questions", questions);
    }
    if (skippedQuestion(body)) {
      extra.put("skipped", true);
    }
    return extra.isEmpty() ? null : extra;
  }

  private static List<Map<String, Object>> parseQuestions(JsonNode args) {
    JsonNode arr = args.path("questions");
    if (!arr.isArray() || arr.isEmpty()) {
      return List.of();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (JsonNode question : arr) {
      Map<String, Object> row = new LinkedHashMap<>();
      String id = firstText(question, "id");
      if (id != null) {
        row.put("id", id);
      }
      String prompt = firstText(question, "prompt", "title", "text");
      if (prompt != null) {
        row.put("prompt", prompt);
      }
      if (question.path("allowMultiple").isBoolean()) {
        row.put("allowMultiple", question.get("allowMultiple").asBoolean());
      } else if (question.path("allow_multiple").isBoolean()) {
        row.put("allowMultiple", question.get("allow_multiple").asBoolean());
      }
      JsonNode opts = question.path("options");
      if (opts.isArray() && !opts.isEmpty()) {
        List<Map<String, Object>> options = new ArrayList<>();
        for (JsonNode opt : opts) {
          Map<String, Object> option = new LinkedHashMap<>();
          String optId = firstText(opt, "id");
          String label = firstText(opt, "label", "text", "name");
          if (optId != null) {
            option.put("id", optId);
          }
          if (label != null) {
            option.put("label", label);
          }
          if (!option.isEmpty()) {
            options.add(option);
          }
        }
        if (!options.isEmpty()) {
          row.put("options", options);
        }
      }
      if (!row.isEmpty()) {
        out.add(row);
      }
    }
    return out;
  }

  private static boolean skippedQuestion(JsonNode body) {
    if (body == null || body.isMissingNode() || body.isNull()) {
      return false;
    }
    JsonNode result = body.path("result");
    if (result.has("rejected") || result.path("rejected").isObject()) {
      return true;
    }
    String err = firstText(result.path("error"), "errorMessage", "message");
    return err != null && err.toLowerCase().contains("skip");
  }

  private static boolean askQuestionTool(String tool) {
    return tool != null && tool.toLowerCase().contains("askquestion");
  }

  private static Integer exitCode(JsonNode body) {
    JsonNode success = body.path("result").path("success");
    if (success.path("exitCode").isNumber()) {
      return success.get("exitCode").asInt();
    }
    if (success.path("exit_code").isNumber()) {
      return success.get("exit_code").asInt();
    }
    if (body.path("result").path("exitCode").isNumber()) {
      return body.path("result").get("exitCode").asInt();
    }
    return null;
  }

  private static boolean fileBodyTool(String tool) {
    if (tool == null) {
      return false;
    }
    String t = tool.toLowerCase();
    return t.contains("read") || t.contains("write") || t.contains("edit") || t.contains("strreplace");
  }

  private static boolean exploreName(String tool) {
    if (tool == null) {
      return false;
    }
    String t = tool.toLowerCase();
    return t.contains("grep") || t.contains("glob") || t.contains("search") || t.contains("explore");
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

  private static String firstText(JsonNode node, String... keys) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    for (String key : keys) {
      String v = node.path(key).asText("");
      if (!v.isBlank()) {
        return v;
      }
    }
    return null;
  }

  private static String clip(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    String t = text.trim();
    if (t.length() <= SNIPPET) {
      return t;
    }
    return t.substring(0, SNIPPET) + "…";
  }
}
