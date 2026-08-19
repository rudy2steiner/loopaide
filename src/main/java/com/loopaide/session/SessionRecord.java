package com.loopaide.session;

/** One row in `$LOOP_HOME/sessions/index.json`. */
public record SessionRecord(
    String workerId, String kind, String cwd, String createdAt, String lastAt, String pending, String title) {}
