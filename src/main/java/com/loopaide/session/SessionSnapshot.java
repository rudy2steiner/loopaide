package com.loopaide.session;

import java.util.List;
import java.util.Map;

/** GET-style restore: merged Chat events plus one-line activity. */
public record SessionSnapshot(String workerId, List<Map<String, Object>> events, String activity) {
  public SessionSnapshot {
    workerId = workerId == null ? "" : workerId;
    events = events == null ? List.of() : List.copyOf(events);
    activity = activity == null ? "" : activity;
  }
}
