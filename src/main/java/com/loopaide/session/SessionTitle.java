package com.loopaide.session;

final class SessionTitle {
  private static final int PLACEHOLDER_MAX = 16;

  private SessionTitle() {}

  static String placeholder(String userText) {
    String one = oneLine(userText);
    if (one.isEmpty()) {
      return "";
    }
    return one.length() > PLACEHOLDER_MAX ? one.substring(0, PLACEHOLDER_MAX) : one;
  }

  static String prompt(String userText, String assistantText) {
    return """
        请生成一个 8-16 字中文对话标题。
        要求：
        - 概括用户要做什么，保留关键文件、函数、技术名词。
        - 不要使用“请帮我”“新对话”“cursor”等泛化表述。
        - 直接返回标题文字，不加引号、不加标点、不加说明。

        用户首条消息：
        %s

        首轮回复摘要：
        %s
        """
        .formatted(nullToEmpty(userText), blankToNone(assistantText));
  }

  static String clean(String raw) {
    String title =
        nullToEmpty(raw)
            .trim()
            .replaceFirst("^[-*•\\d.\\s]+", "")
            .replaceAll("^[\"'“”‘’「」『』]+|[\"'“”‘’「」『』。！？,.，、；;：:]+$", "");
    title = oneLine(title);
    if (title.length() > 20) {
      title = title.substring(0, 20);
    }
    if (title.isEmpty() || generic(title)) {
      return "";
    }
    return title;
  }

  static boolean canReplace(String currentTitle, String userText) {
    String current = currentTitle == null ? "" : currentTitle.trim();
    if (current.isEmpty()) {
      return true;
    }
    String placeholder = placeholder(userText);
    return !placeholder.isEmpty() && current.equals(placeholder);
  }

  private static boolean generic(String title) {
    String lower = title.toLowerCase();
    return "新对话".equals(title)
        || "cursor".equals(lower)
        || "codex".equals(lower)
        || title.startsWith("请帮我");
  }

  private static String oneLine(String text) {
    return nullToEmpty(text).trim().replaceAll("\\s+", " ");
  }

  private static String blankToNone(String text) {
    String one = oneLine(text);
    return one.isEmpty() ? "无" : one;
  }

  private static String nullToEmpty(String s) {
    return s == null ? "" : s;
  }
}
