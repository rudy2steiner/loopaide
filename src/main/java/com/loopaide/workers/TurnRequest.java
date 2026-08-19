package com.loopaide.workers;

import java.nio.file.Path;

public record TurnRequest(
    String loopId,
    String goal,
    String mode,
    String userMessage,
    String taskSnapshotJson,
    String extraSystemPrompt,
    Path cwd,
    String cliMode,
    String model) {
  public TurnRequest(String loopId, String goal, String mode, String userMessage, String taskSnapshotJson) {
    this(loopId, goal, mode, userMessage, taskSnapshotJson, "", null, null, null);
  }

  public TurnRequest(
      String loopId,
      String goal,
      String mode,
      String userMessage,
      String taskSnapshotJson,
      String extraSystemPrompt) {
    this(loopId, goal, mode, userMessage, taskSnapshotJson, extraSystemPrompt, null, null, null);
  }

  public TurnRequest(
      String loopId,
      String goal,
      String mode,
      String userMessage,
      String taskSnapshotJson,
      String extraSystemPrompt,
      Path cwd) {
    this(loopId, goal, mode, userMessage, taskSnapshotJson, extraSystemPrompt, cwd, null, null);
  }
}
