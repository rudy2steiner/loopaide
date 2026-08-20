package com.loopaide.workers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface SubAgent {
  String kind();

  Optional<WorkerTypes.Discovered> discover();

  boolean selectableAsMain();

  boolean selectableAsSub();

  WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req);

  WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req);

  WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req);

  default boolean supportsPersistentSession() {
    return false;
  }

  default PersistentSession createPersistentSession(WorkerTypes.PersistentSessionRequest req)
      throws java.io.IOException {
    throw new UnsupportedOperationException();
  }

  Optional<WorkerTypes.StreamEvent> parseLine(String line);

  String formatWorkerId(String nativeSessionId);

  Optional<String> parseNativeId(String workerId);

  default List<Map<String, String>> models() {
    return List.of();
  }
}
