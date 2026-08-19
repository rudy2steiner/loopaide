package com.loopaide.workers;

import java.util.Optional;

public interface SubAgent {
  String kind();

  Optional<WorkerTypes.Discovered> discover();

  boolean selectableAsMain();

  boolean selectableAsSub();

  WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req);

  WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req);

  WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req);

  Optional<WorkerTypes.StreamEvent> parseLine(String line);

  String formatWorkerId(String nativeSessionId);

  Optional<String> parseNativeId(String workerId);
}
