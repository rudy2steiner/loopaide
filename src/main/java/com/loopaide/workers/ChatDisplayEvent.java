package com.loopaide.workers;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public record ChatDisplayEvent(
    String type, String callId, String tool, String path, Integer totalLines, String text, Map<String, Object> extra) {

  public ChatDisplayEvent(String type, String callId, String tool, String path, Integer totalLines, String text) {
    this(type, callId, tool, path, totalLines, text, null);
  }

  public String activity() {
    if (askQuestion()) {
      if (skipped()) {
        return "";
      }
      if (text != null && !text.isBlank()) {
        String one = text.trim().replace('\n', ' ');
        return "等待用户回答：" + (one.length() > 40 ? one.substring(0, 40) + "…" : one);
      }
      return "等待用户回答";
    }
    if (toolKind("read") && path != null && !path.isBlank()) {
      return "Reading " + path;
    }
    if ((toolKind("edit") || toolKind("strreplace")) && path != null && !path.isBlank()) {
      return (type != null && type.contains("completed") ? "Edited " : "Editing ") + path;
    }
    if (toolKind("write") && path != null && !path.isBlank()) {
      return "Writing " + path;
    }
    if (exploreTool()) {
      int files = totalLines == null ? 0 : totalLines;
      if (files > 0) {
        return "Explored " + files + " files, 1 search";
      }
      return "Explored files, 1 search";
    }
    if (path != null && !path.isBlank()) {
      String kind = tool == null || tool.isBlank() ? "tool" : tool;
      return kind + " " + path;
    }
    if (text != null && !text.isBlank()) {
      String one = text.trim().replace('\n', ' ');
      return one.length() > 80 ? one.substring(0, 80) + "…" : one;
    }
    return tool == null ? "" : tool;
  }

  public Map<String, Object> toCard() {
    Map<String, Object> card = new LinkedHashMap<>();
    card.put("type", type);
    if (callId != null && !callId.isBlank()) {
      card.put("callId", callId);
    }
    if (tool != null && !tool.isBlank()) {
      card.put("tool", tool);
    }
    if (path != null && !path.isBlank()) {
      card.put("path", path);
    }
    if (totalLines != null) {
      card.put("totalLines", totalLines);
    }
    if (text != null && !text.isBlank()) {
      card.put("text", text);
    }
    String activity = activity();
    if (activity != null && !activity.isBlank()) {
      card.put("activity", activity);
    }
    if (extra != null) {
      for (var entry : extra.entrySet()) {
        if (entry.getKey() != null && entry.getValue() != null && !card.containsKey(entry.getKey())) {
          card.put(entry.getKey(), entry.getValue());
        }
      }
    }
    return card;
  }

  public ChatDisplayEvent withId(String id) {
    if (id == null || id.isBlank()) {
      return this;
    }
    Map<String, Object> next = extra == null ? new LinkedHashMap<>() : new LinkedHashMap<>(extra);
    next.put("id", id);
    return new ChatDisplayEvent(type, callId, tool, path, totalLines, text, next);
  }

  public ChatDisplayEvent withText(String nextText) {
    return new ChatDisplayEvent(type, callId, tool, path, totalLines, nextText, extra);
  }

  public boolean complete() {
    return extra != null && Boolean.TRUE.equals(extra.get("complete"));
  }

  public boolean skippedAsk() {
    return askQuestion() && skipped();
  }

  private boolean skipped() {
    return extra != null && Boolean.TRUE.equals(extra.get("skipped"));
  }

  private boolean askQuestion() {
    return toolKind("askquestion");
  }

  private boolean exploreTool() {
    return toolKind("grep")
        || toolKind("glob")
        || toolKind("search")
        || toolKind("semsearch")
        || toolKind("explore");
  }

  private boolean toolKind(String want) {
    if (tool == null || want == null) {
      return false;
    }
    return tool.toLowerCase(Locale.ROOT).contains(want);
  }
}
