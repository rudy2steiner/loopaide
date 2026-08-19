package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.workers.SupervisorTurn;

/** Deterministic loop commands. Implementations must not branch on concrete CLI kind names. */
public interface LoopService {
  Loop plan(String goal, boolean newLoop, String mainKindOverride);

  String planAndReply(String goal, boolean newLoop, String mainKindOverride);

  Loop plan(
      String name,
      String goal,
      String workspace,
      boolean newLoop,
      String mainKindOverride);

  Loop tick(String loopId);

  String chat(String loopId, String message);

  default String chat(String loopId, String message, String cliMode, String model) {
    return chat(loopId, message);
  }

  void watchOnce();

  Loop continueTask(String loopId, String taskId, String prompt);

  default Loop continueTask(String loopId, String taskId, String prompt, String cliMode, String model) {
    return continueTask(loopId, taskId, prompt);
  }

  Loop stop(String loopId, String taskId);

  Loop stopMain(String loopId);

  Loop addTask(String loopId, String title, String assignee);

  Loop assign(String loopId, String taskId, String assignee);

  Loop bind(String loopId, String taskId, String workerId);

  Loop done(String loopId, String taskId);

  Loop fail(String loopId, String taskId);

  Loop setMain(String loopId, String mainKind);

  Loop kick(String loopId, String taskId);

  Loop apply(String loopId);

  Loop stageAdvance(String loopId, String stageId);

  Loop writeArtifact(String loopId, String name, String text);

  SpecStatus specStatus(String loopId);

  Loop applyTurn(String loopId, SupervisorTurn turn);

  Loop use(String loopId);

  void archive(String loopId);
}
