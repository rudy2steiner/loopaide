package com.loopaide.workers;

import java.util.Optional;

final class CliStderr {
  private CliStderr() {}

  static Optional<String> message(String line) {
    if (line == null) {
      return Optional.empty();
    }
    String trimmed = line.trim();
    String prefix = "ActionRequiredError:";
    if (!trimmed.startsWith(prefix)) {
      return Optional.empty();
    }
    String msg = trimmed.substring(prefix.length()).trim();
    return msg.isBlank() ? Optional.empty() : Optional.of(msg);
  }
}
