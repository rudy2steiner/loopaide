package com.loopaide.session;

/** One row for GET /api/sessions (index + activity from the jsonl ledger). */
public record SessionListItem(
    String workerId,
    String kind,
    String cwd,
    String createdAt,
    String lastAt,
    String activity,
    String title,
    String pending) {
  public SessionListItem {
    workerId = workerId == null ? "" : workerId;
    kind = kind == null ? "" : kind;
    cwd = cwd == null ? "" : cwd;
    createdAt = createdAt == null ? "" : createdAt;
    lastAt = lastAt == null ? "" : lastAt;
    activity = activity == null ? "" : activity;
    title = title == null ? "" : title;
    pending = pending == null ? "" : pending;
  }
}
