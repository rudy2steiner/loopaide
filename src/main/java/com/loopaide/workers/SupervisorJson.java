package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

final class SupervisorJson {
  private SupervisorJson() {}

  static SupervisorTurn parse(String text) {
    JsonNode node = readObject(text);
    List<SupervisorTurn.TaskSpec> tasks = new ArrayList<>();
    for (JsonNode t : node.path("tasks")) {
      tasks.add(
          new SupervisorTurn.TaskSpec(
              t.path("id").asText(""),
              t.path("title").asText(""),
              t.path("assignee").asText(""),
              t.path("prompt").asText(""),
              stringList(t.get("dependsOn")),
              t.path("stage").asText("")));
    }
    List<SupervisorTurn.ContinueSpec> continues = new ArrayList<>();
    for (JsonNode c : node.path("continues")) {
      continues.add(new SupervisorTurn.ContinueSpec(c.path("taskId").asText(""), c.path("prompt").asText("")));
    }
    List<SupervisorTurn.Criterion> criteria = new ArrayList<>();
    for (JsonNode c : node.path("criteria")) {
      criteria.add(
          new SupervisorTurn.Criterion(
              c.path("id").asText(""),
              c.path("text").asText(""),
              c.path("cite").asText("")));
    }
    return new SupervisorTurn(
        node.path("goal").asText(""),
        List.copyOf(tasks),
        List.copyOf(continues),
        node.path("notes").asText(""),
        node.path("assistantText").asText(""),
        List.copyOf(criteria),
        node.path("design").asText(""),
        node.path("verify").asText(""),
        node.path("decisions").asText(""),
        node.path("exit").asText(""));
  }

  private static JsonNode readObject(String text) {
    if (text == null || text.isBlank()) {
      throw new WorkerException("主 agent 输出无法解析为监督 JSON");
    }
    String trimmed = text.trim();
    JsonNode node = Json.object(trimmed).orElse(null);
    if (isTurnObject(node)) {
      return node;
    }
    String fenced = lastJsonFence(trimmed);
    node = Json.object(fenced).orElse(null);
    if (isTurnObject(node)) {
      return node;
    }
    node = lastEmbeddedObject(trimmed);
    if (node != null) {
      return node;
    }
    throw new WorkerException("主 agent 输出无法解析为监督 JSON");
  }

  private static boolean isTurnObject(JsonNode node) {
    return node != null && node.isObject() && node.path("tasks").isArray();
  }

  private static String lastJsonFence(String text) {
    int marker = text.lastIndexOf("```json");
    if (marker < 0) {
      return null;
    }
    int start = marker + "```json".length();
    if (start < text.length() && text.charAt(start) == '\r') {
      start++;
    }
    if (start < text.length() && text.charAt(start) == '\n') {
      start++;
    }
    int end = text.indexOf("```", start);
    if (end < 0) {
      return text.substring(start).trim();
    }
    return text.substring(start, end).trim();
  }

  private static JsonNode lastEmbeddedObject(String text) {
    JsonNode lastWithTasks = null;
    for (int i = 0; i < text.length(); i++) {
      if (text.charAt(i) != '{') {
        continue;
      }
      JsonNode node = Json.firstObject(text.substring(i)).orElse(null);
      if (node == null) {
        continue;
      }
      if (isTurnObject(node)) {
        lastWithTasks = node;
      }
    }
    return lastWithTasks;
  }

  private static List<String> stringList(JsonNode node) {
    if (node == null || !node.isArray()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (JsonNode n : node) {
      out.add(n.asText());
    }
    return List.copyOf(out);
  }
}
