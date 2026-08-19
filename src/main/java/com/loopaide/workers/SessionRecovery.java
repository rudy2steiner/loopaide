package com.loopaide.workers;

import java.nio.file.Path;

/** Resumes a native session, or spawns a bounded replay only when that is still safe. */
public final class SessionRecovery {
  private SessionRecovery() {}

  public static WorkerTypes.SpawnSpec resumeOrReplay(
      SubAgent agent,
      String nativeId,
      String prompt,
      Path cwd,
      SessionJournal journal,
      String loopId,
      String taskId,
      String artifactSnapshot) {
    return resumeOrReplay(agent, nativeId, prompt, cwd, journal, loopId, taskId, artifactSnapshot, null, null);
  }

  public static WorkerTypes.SpawnSpec resumeOrReplay(
      SubAgent agent,
      String nativeId,
      String prompt,
      Path cwd,
      SessionJournal journal,
      String loopId,
      String taskId,
      String artifactSnapshot,
      String cliMode,
      String model) {
    try {
      return agent.resume(new WorkerTypes.ResumeRequest(nativeId, prompt, cwd, cliMode, model));
    } catch (UnrecoverableSessionException e) {
      if (journal != null && journal.hasAssistantOrTool(loopId, taskId)) {
        throw e;
      }
      String replay =
          SessionReplay.wrap(
              prompt,
              journal == null ? "" : journal.transcript(loopId, taskId),
              artifactSnapshot);
      return agent.spawn(new WorkerTypes.SpawnRequest(replay, cwd, cliMode, model));
    }
  }
}
