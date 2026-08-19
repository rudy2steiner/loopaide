package com.loopaide.store;

import java.util.List;
import java.util.Optional;

public interface Store {
  List<Loop> listLoops();

  Optional<Loop> get(String id);

  void put(Loop loop);

  Loop create(String goal, String mainAgent, String mainKind, String mainAgentBin, String defaultSubAgent);

  Loop create(
      String name,
      String goal,
      String workspace,
      String mainAgent,
      String mainKind,
      String mainAgentBin,
      String defaultSubAgent);

  void archive(String id);

  Optional<String> currentId();

  void use(String id);

  LoopArtifacts artifacts(String loopId);

  void appendChat(String loopId, String jsonLine);

  List<String> readChat(String loopId);

  void appendLog(String loopId, String workerKey, String ndjsonLine);

  List<String> readLog(String loopId, String workerKey);

  void appendEvent(String loopId, String taskId, String jsonLine);

  List<String> readEvents(String loopId, String taskId);
}
