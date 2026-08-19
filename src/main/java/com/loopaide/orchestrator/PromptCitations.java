package com.loopaide.orchestrator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Inlines path:line / path:start-end snippets from a workspace before spawn. */
final class PromptCitations {
  private static final int CONTEXT = 2;
  private static final int MAX_LINES = 80;
  private static final Pattern CITE =
      Pattern.compile(
          "(?<![\\w./])(@?(?:\\.{1,2}/|[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+)(?::(\\d+)(?:-(\\d+))?)?");

  private PromptCitations() {}

  static String expand(String prompt, Path workspace) {
    if (prompt == null || prompt.isBlank()) {
      return prompt;
    }
    Path root = workspace.toAbsolutePath().normalize();
    Matcher m = CITE.matcher(prompt);
    StringBuilder extra = new StringBuilder();
    while (m.find()) {
      String raw = m.group(1);
      boolean at = raw.startsWith("@");
      String rel = at ? raw.substring(1) : raw;
      String startRaw = m.group(2);
      String endRaw = m.group(3);
      if (rel.isBlank()) {
        continue;
      }
      if (!at && startRaw == null) {
        continue;
      }
      if (!at && !looksLikePath(rel)) {
        continue;
      }
      extra.append(snippet(root, rel, startRaw, endRaw));
    }
    if (extra.isEmpty()) {
      return prompt;
    }
    return prompt + "\n\n" + extra;
  }

  private static boolean looksLikePath(String rel) {
    return rel.contains("/") || rel.contains(".");
  }

  private static String snippet(Path root, String rel, String startRaw, String endRaw) {
    Path target = root.resolve(rel).normalize();
    if (!target.startsWith(root)) {
      throw new IllegalArgumentException("引用路径超出工作区: " + rel);
    }
    if (!Files.isRegularFile(target)) {
      throw new IllegalArgumentException("找不到引用文件: " + rel);
    }
    List<String> lines;
    try {
      lines = Files.readAllLines(target, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalArgumentException("无法读取引用文件: " + rel, e);
    }
    int from;
    int to;
    if (startRaw == null) {
      from = 1;
      to = Math.min(lines.size(), MAX_LINES);
    } else {
      int start = parseLine(startRaw);
      int end = endRaw == null ? start : parseLine(endRaw);
      if (start < 1 || end < 1 || end < start) {
        throw new IllegalArgumentException("引用行号无效: " + rel);
      }
      if (start > lines.size() || end > lines.size()) {
        throw new IllegalArgumentException("行号超出文件末尾: " + rel);
      }
      from = Math.max(1, start - CONTEXT);
      to = Math.min(lines.size(), end + CONTEXT);
    }
    if (to - from + 1 > MAX_LINES) {
      to = from + MAX_LINES - 1;
    }
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(rel).append(':').append(from).append('-').append(to).append('\n');
    for (int i = from; i <= to; i++) {
      sb.append(i).append('|').append(lines.get(i - 1)).append('\n');
    }
    return sb.toString();
  }

  private static int parseLine(String raw) {
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("引用行号无效");
    }
  }
}
