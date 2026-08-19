package com.loopaide.workers;

/** Builds a bounded replacement prompt when a native session cannot be resumed. */
public final class SessionReplay {
  private SessionReplay() {}

  public static String wrap(String currentPrompt, String transcript, String artifactSnapshot) {
    StringBuilder sb = new StringBuilder();
    sb.append("先前 session 不可恢复，以下是 daemon 保存的有界上下文。\n");
    if (transcript != null && !transcript.isBlank()) {
      sb.append("\n# 历史\n").append(transcript).append('\n');
    }
    if (artifactSnapshot != null && !artifactSnapshot.isBlank()) {
      sb.append("\n# 当前产物快照\n").append(artifactSnapshot).append('\n');
    }
    sb.append("\n# 本轮\n").append(currentPrompt == null ? "" : currentPrompt);
    return sb.toString();
  }
}
