package com.loopaide.workers;

import java.util.Optional;

/**
 * One assistant message per turn. Token deltas append; a complete snapshot seals the
 * current generation; CLI retry/reconnect is ignored until the next tool.
 */
public final class AssistantStream {
  private final StringBuilder body = new StringBuilder();
  private boolean sealed;
  private int generationStart;

  public Optional<String> onDelta(String token) {
    if (token == null || token.isEmpty() || sealed) {
      return Optional.empty();
    }
    if (body.length() >= token.length() && body.toString().endsWith(token)) {
      return Optional.empty();
    }
    body.append(token);
    return Optional.of(token);
  }

  public void onComplete(String snapshot) {
    if (sealed || snapshot == null || snapshot.isBlank()) {
      return;
    }
    String cur = body.substring(generationStart);
    if (cur.isEmpty()) {
      body.append(snapshot);
    } else if (snapshot.startsWith(cur)) {
      body.setLength(generationStart);
      body.append(snapshot);
    } else if (cur.startsWith(snapshot) || cur.contains(snapshot)) {
      // Keep a longer streamed response when the final event is a stale subset.
    } else {
      body.setLength(generationStart);
      body.append(snapshot);
    }
    sealed = true;
  }

  public void onTool() {
    sealed = false;
    if (body.length() > 0 && body.charAt(body.length() - 1) != '\n') {
      body.append('\n');
    }
    generationStart = body.length();
  }

  public void onRetry() {
    sealed = true;
  }

  public String generationText() {
    return body.substring(generationStart);
  }

  public String text() {
    return body.toString();
  }
}
