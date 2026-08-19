package com.loopaide.workers;

import java.util.Optional;

/** Starts a CLI from a SpawnSpec. Tests may no-op. */
public interface TaskLauncher {
  TaskLauncher NOOP = (agent, spec, loopId, taskId, listener) -> Optional.empty();

  Optional<Started> launch(
      SubAgent agent, WorkerTypes.SpawnSpec spec, String loopId, String taskId, Listener listener);

  record Started(long pid, String workerId) {}

  interface Listener {
    void onEvent(WorkerTypes.StreamEvent event, String workerId, long pid);

    void onExit(int exitCode, boolean terminalSuccess, boolean terminalFailure, long pid);
  }
}
