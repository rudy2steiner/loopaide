package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Parses Cursor stream-json lines into Chat UI deltas and tool cards. Does not score tasks. */
public final class ChatDisplayParser {
  private static final int SNIPPET = 200;

  private ChatDisplayParser() {}

  public static Optional<ChatDisplayEvent> parse(String line) {
    Optional<JsonNode> node = Json.object(line);
    if (node.isPresent()) {
      Optional<ChatDisplayEvent> parsed = parse(node.get());
      if (parsed.isPresent()) {
        return parsed;
      }
      if ("stream_event".equals(node.get().path("type").asText(""))) {
        return Optional.empty();
      }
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
      if (event.isEmpty() || "assistant".equals(event.get().type()) || "thinking".equals(event.get().type())) {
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
    String method = node.path("method").asText("");
    if (!method.isBlank()) {
      return codexAppServer(node, method);
    }
    String type = node.path("type").asText("");
    if ("stream_event".equals(type)) {
      return streamEvent(node.path("event"));
    }
    if ("system".equals(type)) {
      String subtype = node.path("subtype").asText("");
      if ("task_started".equals(subtype)
          || "task_progress".equals(subtype)
          || "task_notification".equals(subtype)) {
        return qoderTaskEvent(node, subtype);
      }
      if ("init".equals(subtype)) {
        return Optional.of(new ChatDisplayEvent("activity", null, null, null, null, "Starting agent…"));
      }
      return Optional.empty();
    }
    if ("assistant".equals(type)) {
      Optional<ChatDisplayEvent> qoder = qoderAssistant(node);
      if (qoder.isPresent()) {
        return qoder;
      }
      return assistantDelta(node);
    }
    if ("user".equals(type)) {
      Optional<ChatDisplayEvent> qoder = qoderUser(node);
      if (qoder.isPresent()) {
        return qoder;
      }
    }
    if ("thinking".equals(type)) {
      return thinkingDelta(node);
    }
    if ("item.started".equals(type) || "item.completed".equals(type) || "item.updated".equals(type)) {
      return codexItem(node, type);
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

  private static Optional<ChatDisplayEvent> qoderTaskEvent(JsonNode node, String subtype) {
    String taskId = Json.field(node, "task_id");
    String callId = Json.field(node, "tool_use_id");
    if (callId == null || callId.isBlank()) {
      callId = taskId;
    }
    String description = Json.field(node, "description");
    String lastTool = Json.field(node, "last_tool_name");
    String text = description;
    if (text == null || text.isBlank()) {
      text = lastTool;
    }
    String type = switch (subtype) {
      case "task_started" -> "agent.started";
      case "task_notification" -> "agent.completed";
      default -> "agent.progress";
    };
    Map<String, Object> extra = new LinkedHashMap<>();
    if (taskId != null && !taskId.isBlank()) extra.put("taskId", taskId);
    String subagentType = Json.field(node, "subagent_type");
    if (subagentType != null && !subagentType.isBlank()) extra.put("subagentType", subagentType);
    if (lastTool != null && !lastTool.isBlank()) extra.put("lastToolName", lastTool);
    String parent = Json.field(node, "parent_tool_use_id");
    if (parent != null && !parent.isBlank()) extra.put("parentToolUseId", parent);
    String status = Json.field(node, "status");
    if (status != null && !status.isBlank()) extra.put("status", status);
    return Optional.of(new ChatDisplayEvent(type, callId, "Agent", null, null, text, extra));
  }

  /** Maps native Codex app-server notifications without translating them into exec envelopes. */
  private static Optional<ChatDisplayEvent> codexAppServer(JsonNode node, String method) {
    JsonNode params = node.path("params");
    if (!params.isObject()) {
      return Optional.empty();
    }
    return switch (method) {
      case "item/started" -> codexAppServerItem(params.path("item"), false);
      case "item/completed" -> codexAppServerItem(params.path("item"), true);
      case "item/agentMessage/delta" -> codexAppServerDelta("assistant", params);
      case "item/reasoning/summaryTextDelta", "item/reasoning/textDelta" ->
          codexAppServerDelta("thinking", params);
      case "item/commandExecution/outputDelta" ->
          codexAppServerToolDelta(params, "Bash");
      case "item/fileChange/outputDelta" -> codexAppServerToolDelta(params, "Edit");
      case "item/plan/delta" -> codexAppServerToolDelta(params, "Plan");
      case "turn/plan/updated" -> codexAppServerPlan(params);
      case "error", "turn/failed" -> codexAppServerError(params);
      default -> Optional.empty();
    };
  }

  private static Optional<ChatDisplayEvent> codexAppServerError(JsonNode params) {
    String text = firstText(params.path("error"), "message");
    if (text == null || text.isBlank()) {
      text = firstText(params.path("turn").path("error"), "message");
    }
    if (text == null || text.isBlank()) {
      text = firstText(params, "message", "text", "result");
    }
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    String turnId = firstText(params, "turnId");
    if (turnId == null || turnId.isBlank()) {
      turnId = firstText(params.path("turn"), "id");
    }
    String callId = turnId == null || turnId.isBlank() ? "codex-error" : turnId + ":error";
    return Optional.of(new ChatDisplayEvent("tool.completed", callId, "Error", null, null, text));
  }

  private static Optional<ChatDisplayEvent> codexAppServerDelta(String type, JsonNode params) {
    String itemId = Json.field(params, "itemId");
    String delta = Json.text(params.get("delta"));
    if (itemId == null || delta == null || delta.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new ChatDisplayEvent(type, itemId, null, null, null, delta));
  }

  private static Optional<ChatDisplayEvent> codexAppServerToolDelta(JsonNode params, String tool) {
    String itemId = Json.field(params, "itemId");
    String delta = Json.text(params.get("delta"));
    if (itemId == null || delta == null || delta.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new ChatDisplayEvent("tool.started", itemId, tool, null, null, clip(delta)));
  }

  private static Optional<ChatDisplayEvent> codexAppServerPlan(JsonNode params) {
    String turnId = Json.field(params, "turnId");
    JsonNode plan = params.path("plan");
    if (turnId == null || !plan.isArray() || plan.isEmpty()) {
      return Optional.empty();
    }
    List<String> steps = new ArrayList<>();
    for (JsonNode step : plan) {
      String text = firstText(step, "step");
      if (text == null) {
        continue;
      }
      String marker = switch (step.path("status").asText("")) {
        case "completed" -> "✓ ";
        case "inProgress" -> "→ ";
        default -> "○ ";
      };
      steps.add(marker + text);
    }
    if (steps.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new ChatDisplayEvent("tool.started", turnId + ":plan", "Plan", null, null, clip(String.join(" · ", steps))));
  }

  private static Optional<ChatDisplayEvent> codexAppServerItem(JsonNode item, boolean completed) {
    if (!item.isObject()) {
      return Optional.empty();
    }
    String itemType = item.path("type").asText("");
    String itemId = firstText(item, "id");
    if ("agentMessage".equals(itemType)) {
      String text = firstText(item, "text");
      if (text == null || text.isBlank()) {
        return Optional.empty();
      }
      return Optional.of(
          new ChatDisplayEvent(
              "assistant", itemId, null, null, null, text, completed ? Map.of("complete", true) : null));
    }
    if ("reasoning".equals(itemType)) {
      if (completed) {
        return Optional.of(
            new ChatDisplayEvent("thinking", itemId, null, null, null, null, Map.of("complete", true)));
      }
      return Optional.empty();
    }
    if ("commandExecution".equals(itemType) || "mcpToolCall".equals(itemType)) {
      String command = firstText(item, "command", "tool", "name", "server");
      String output = firstText(item, "aggregatedOutput", "output", "result");
      String text = completed && output != null && !output.isBlank() ? clip(output) : command;
      String tool = "commandExecution".equals(itemType) ? "Bash" : firstText(item, "tool", "name", "server");
      return Optional.of(
          new ChatDisplayEvent(completed ? "tool.completed" : "tool.started", itemId, tool, null, null, text));
    }
    if ("fileChange".equals(itemType)) {
      String path = codexAppServerFilePath(item);
      String text = firstText(item, "description", "text");
      return Optional.of(
          new ChatDisplayEvent(completed ? "tool.completed" : "tool.started", itemId, "Edit", path, null, text));
    }
    if ("plan".equals(itemType)) {
      String text = firstText(item, "text");
      return text == null || text.isBlank()
          ? Optional.empty()
          : Optional.of(
              new ChatDisplayEvent(completed ? "tool.completed" : "tool.started", itemId, "Plan", null, null, text));
    }
    return Optional.empty();
  }

  private static String codexAppServerFilePath(JsonNode item) {
    String direct = firstText(item, "path", "filePath");
    if (direct != null) {
      return direct;
    }
    JsonNode changes = item.path("changes");
    if (!changes.isArray() || changes.isEmpty()) {
      return null;
    }
    return firstText(changes.get(0), "path", "filePath");
  }

  /** Maps Codex exec --json item lifecycle events onto the shared display model. */
  private static Optional<ChatDisplayEvent> codexItem(JsonNode node, String envelopeType) {
    JsonNode item = node.path("item");
    if (!item.isObject()) return Optional.empty();
    String itemType = item.path("type").asText("");
    String id = firstText(item, "id");
    boolean completed = "item.completed".equals(envelopeType);
    if ("agent_message".equals(itemType)) {
      String text = firstText(item, "text");
      return text == null || text.isBlank()
          ? Optional.empty()
          : Optional.of(new ChatDisplayEvent("assistant", id, null, null, null, text,
              completed ? Map.of("complete", true) : null));
    }
    if ("reasoning".equals(itemType)) {
      String text = firstText(item, "text", "summary");
      return text == null || text.isBlank()
          ? Optional.empty()
          : Optional.of(new ChatDisplayEvent("thinking", id, null, null, null, text));
    }
    if ("command_execution".equals(itemType) || "mcp_tool_call".equals(itemType)) {
      String command = firstText(item, "command", "name", "server", "tool");
      String output = firstText(item, "aggregated_output", "output", "result");
      String text = completed && output != null && !output.isBlank() ? clip(output) : command;
      String tool = "command_execution".equals(itemType) ? "Bash" : firstText(item, "name", "tool");
      String eventType = completed ? "tool.completed" : "tool.started";
      return Optional.of(new ChatDisplayEvent(eventType, id, tool, null, null, text));
    }
    if ("file_change".equals(itemType) || "file_edit".equals(itemType)) {
      String path = firstText(item, "path", "file_path");
      String text = firstText(item, "description", "text");
      return Optional.of(new ChatDisplayEvent(
          completed ? "tool.completed" : "tool.started", id, "Edit", path, null, text));
    }
    return Optional.empty();
  }

  private static Optional<ChatDisplayEvent> qoderAssistant(JsonNode node) {
    JsonNode message = node.path("message");
    if (!message.isObject() || !"assistant".equals(message.path("role").asText(""))) {
      return Optional.empty();
    }
    JsonNode content = message.path("content");
    if (!content.isArray()) {
      return Optional.empty();
    }
    ChatDisplayEvent chosen = null;
    for (JsonNode block : content) {
      String blockType = block.path("type").asText("");
      if ("tool_use".equals(blockType)) {
        String id = Json.field(block, "id");
        String name = Json.field(block, "name");
        JsonNode input = block.path("input");
        String path = qoderPath(input);
        String text = qoderToolDescription(name, input);
        Map<String, Object> extra = qoderToolExtra(name, input);
        String parentToolUseId = Json.field(node, "parent_tool_use_id");
        if (parentToolUseId != null && !parentToolUseId.isBlank()) {
          extra = new LinkedHashMap<>(extra);
          extra.put("parentToolUseId", parentToolUseId);
        }
        chosen = new ChatDisplayEvent("tool.started", id, name, path, null, text, extra);
      } else if ("text".equals(blockType)) {
        String text = Json.field(block, "text");
        if (text != null && !text.isBlank() && chosen == null) {
          chosen = new ChatDisplayEvent("assistant", null, null, null, null, text);
        }
      } else if ("thinking".equals(blockType)) {
        String thinking = Json.field(block, "thinking");
        if (thinking != null && !thinking.isBlank() && chosen == null) {
          chosen = new ChatDisplayEvent("thinking", null, null, null, null, thinking);
        }
      }
    }
    return Optional.ofNullable(chosen);
  }

  private static Optional<ChatDisplayEvent> qoderUser(JsonNode node) {
    JsonNode message = node.path("message");
    if (!message.isObject() || !"user".equals(message.path("role").asText(""))) {
      return Optional.empty();
    }
    JsonNode content = message.path("content");
    if (!content.isArray()) {
      return Optional.empty();
    }
    for (JsonNode block : content) {
      if ("tool_result".equals(block.path("type").asText(""))) {
        String callId = Json.field(block, "tool_use_id");
        String text = clip(Json.text(block.get("content")));
        Map<String, Object> extra = new LinkedHashMap<>();
        Integer exitCode = firstNumber(block.path("tool_use_result"), "exitCode", "exit_code");
        if (exitCode != null) {
          extra.put("exitCode", exitCode);
        }
        return Optional.of(new ChatDisplayEvent("tool.completed", callId, null, null, null, text, extra.isEmpty() ? null : extra));
      }
    }
    return Optional.empty();
  }

  private static Optional<ChatDisplayEvent> streamEvent(JsonNode event) {
    String eventType = event.path("type").asText("");
    if ("content_block_start".equals(eventType)) {
      JsonNode block = event.path("content_block");
      if ("tool_use".equals(block.path("type").asText(""))) {
        String id = firstText(block, "id");
        String name = firstText(block, "name");
        JsonNode input = block.path("input");
        String path = firstText(input, "path", "file_path");
        return Optional.of(new ChatDisplayEvent("tool.started", id, name, path, null, name));
      }
    }
    if ("content_block_delta".equals(eventType)) {
      JsonNode delta = event.path("delta");
      String deltaType = delta.path("type").asText("");
      if ("thinking_delta".equals(deltaType)) {
        String thinking = Json.field(delta, "thinking");
        if (thinking != null && !thinking.isBlank()) {
          return Optional.of(new ChatDisplayEvent("thinking", null, null, null, null, thinking));
        }
      }
      if ("text_delta".equals(deltaType)) {
        String text = Json.field(delta, "text");
        if (text != null && !text.isBlank()) {
          return Optional.of(new ChatDisplayEvent("assistant", null, null, null, null, text));
        }
      }
      if ("input_json_delta".equals(deltaType)) {
        return Optional.empty();
      }
      return Optional.empty();
    }
    if ("message_stop".equals(eventType)) {
      Map<String, Object> extra = new LinkedHashMap<>();
      extra.put("complete", true);
      return Optional.of(new ChatDisplayEvent("thinking", null, null, null, null, null, extra));
    }
    return Optional.empty();
  }

  private static String qoderPath(JsonNode input) {
    if (input == null || !input.isObject()) {
      return null;
    }
    return firstText(input, "file_path", "path", "target");
  }

  private static String qoderToolDescription(String tool, JsonNode input) {
    if (input == null || !input.isObject()) {
      return tool;
    }
    String description = firstText(input, "description", "command", "query", "pattern");
    if (description != null) {
      return description;
    }
    String path = qoderPath(input);
    if (path != null) {
      return path;
    }
    return tool;
  }

  private static Map<String, Object> qoderToolExtra(String tool, JsonNode input) {
    if (tool == null || input == null || !input.isObject()) {
      return null;
    }
    return mergeExtra(
        mergeExtra(qoderReadRangeExtra(tool, input), qoderEditExtra(tool, input)),
        qoderAskQuestionExtra(tool, input));
  }

  private static Map<String, Object> qoderReadRangeExtra(String tool, JsonNode input) {
    if (tool == null || !tool.toLowerCase(Locale.ROOT).contains("read") || input == null || !input.isObject()) {
      return null;
    }
    Integer start = firstNumber(input, "offset", "start_line", "startLine");
    Integer end = firstNumber(input, "end_line", "endLine");
    Integer limit = firstNumber(input, "limit");
    if (start != null && end == null && limit != null && limit > 0) {
      end = start + limit - 1;
    }
    if (start == null && end == null) {
      return null;
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    if (start != null) {
      extra.put("startLine", start);
    }
    if (end != null) {
      extra.put("endLine", end);
    }
    return extra;
  }

  private static Map<String, Object> qoderEditExtra(String tool, JsonNode input) {
    if (tool == null || input == null || !input.isObject()) {
      return null;
    }
    String t = tool.toLowerCase(Locale.ROOT);
    if (!t.contains("edit") && !t.contains("strreplace")) {
      return null;
    }
    String oldString = firstText(input, "old_string", "oldString");
    String newString = firstText(input, "new_string", "newString");
    if (oldString == null && newString == null) {
      return null;
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    if (oldString != null) {
      extra.put("oldString", clipEdit(oldString));
    }
    if (newString != null) {
      extra.put("newString", clipEdit(newString));
    }
    return extra;
  }

  private static Map<String, Object> qoderAskQuestionExtra(String tool, JsonNode input) {
    if (!askQuestionTool(tool)) {
      return null;
    }
    return askQuestionExtra(tool, input, null);
  }

  private static Optional<ChatDisplayEvent> thinkingDelta(JsonNode node) {
    if (!node.hasNonNull("timestamp_ms")) {
      return Optional.empty();
    }
    if ("completed".equals(node.path("subtype").asText(""))) {
      Map<String, Object> extra = new LinkedHashMap<>();
      extra.put("complete", true);
      return Optional.of(new ChatDisplayEvent("thinking", null, null, null, null, null, extra));
    }
    String text = node.path("text").asText("");
    if (text.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(new ChatDisplayEvent("thinking", null, null, null, null, text));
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
        extra =
            mergeExtra(
                mergeExtra(askQuestionExtra(tool, args, body), readRangeExtra(tool, args)),
                editSnippetExtra(tool, args));
        break;
      }
    }
    return Optional.of(new ChatDisplayEvent(type, callId, tool, path, totalLines, text, extra));
  }

  private static Map<String, Object> editSnippetExtra(String tool, JsonNode args) {
    if (tool == null || args == null || !args.isObject()) {
      return null;
    }
    String t = tool.toLowerCase();
    if (!t.contains("edit") && !t.contains("strreplace")) {
      return null;
    }
    String oldString = firstText(args, "old_string", "oldString");
    String newString = firstText(args, "new_string", "newString");
    if (oldString == null && newString == null) {
      return null;
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    if (oldString != null) {
      extra.put("oldString", clipEdit(oldString));
    }
    if (newString != null) {
      extra.put("newString", clipEdit(newString));
    }
    return extra;
  }

  private static String clipEdit(String text) {
    if (text.length() <= 8000) {
      return text;
    }
    return text.substring(0, 8000) + "…";
  }

  private static Map<String, Object> readRangeExtra(String tool, JsonNode args) {
    if (tool == null || !tool.toLowerCase().contains("read") || args == null || !args.isObject()) {
      return null;
    }
    Integer start = firstNumber(args, "offset", "startLine", "start_line");
    Integer end = firstNumber(args, "endLine", "end_line");
    Integer limit = firstNumber(args, "limit");
    if (start != null && end == null && limit != null && limit > 0) {
      end = start + limit - 1;
    }
    if (start == null && end == null) {
      return null;
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    if (start != null) {
      extra.put("startLine", start);
    }
    if (end != null) {
      extra.put("endLine", end);
    }
    return extra;
  }

  private static Map<String, Object> mergeExtra(Map<String, Object> left, Map<String, Object> right) {
    if (left == null || left.isEmpty()) {
      return right;
    }
    if (right == null || right.isEmpty()) {
      return left;
    }
    Map<String, Object> out = new LinkedHashMap<>(left);
    out.putAll(right);
    return out;
  }

  private static Integer firstNumber(JsonNode node, String... keys) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    for (String key : keys) {
      JsonNode value = node.path(key);
      if (value.isNumber()) {
        return value.asInt();
      }
    }
    return null;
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
