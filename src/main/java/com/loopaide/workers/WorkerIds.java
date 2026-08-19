package com.loopaide.workers;

import java.util.Optional;

final class WorkerIds {
  private WorkerIds() {}

  static Optional<String> nativeId(String kind, String workerId) {
    if (kind == null || workerId == null) {
      return Optional.empty();
    }
    String prefix = kind + ":";
    if (!workerId.startsWith(prefix)) {
      return Optional.empty();
    }
    String id = workerId.substring(prefix.length());
    return id.isBlank() ? Optional.empty() : Optional.of(id);
  }
}
