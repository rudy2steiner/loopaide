package com.loopaide.workers;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.store.Store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persists bounded AgentIoLog JSON lines under worker key {@link #KEY}. */
public final class AgentIoArchive {
  public static final String KEY = "agent-io";
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final TypeReference<LinkedHashMap<String, Object>> MAP =
      new TypeReference<>() {};

  private AgentIoArchive() {}

  public static void append(Store store, String loopId, String jsonLine) {
    if (store == null || loopId == null || loopId.isBlank() || jsonLine == null) {
      return;
    }
    store.appendLog(loopId, KEY, jsonLine);
  }

  public static List<String> read(Store store, String loopId) {
    if (store == null || loopId == null || loopId.isBlank()) {
      return List.of();
    }
    List<String> lines = store.readLog(loopId, KEY);
    return lines == null ? List.of() : lines;
  }

  public static List<Map<String, Object>> parse(List<String> lines, String taskIdOrNull) {
    if (lines == null || lines.isEmpty()) {
      return List.of();
    }
    List<Map<String, Object>> events = new ArrayList<>();
    for (String line : lines) {
      if (line == null || line.isBlank()) {
        continue;
      }
      Map<String, Object> row;
      try {
        row = MAPPER.readValue(line, MAP);
      } catch (Exception ignored) {
        continue;
      }
      if (row == null) {
        continue;
      }
      if (taskIdOrNull != null && !taskIdOrNull.isBlank()) {
        Object taskId = row.get("taskId");
        if (taskId == null || !taskIdOrNull.equals(String.valueOf(taskId))) {
          continue;
        }
      }
      events.add(row);
    }
    return events;
  }
}
