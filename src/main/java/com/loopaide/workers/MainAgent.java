package com.loopaide.workers;

import java.util.Optional;

public interface MainAgent {
  String kind();

  Optional<WorkerTypes.Discovered> discover();

  boolean supportsPty();

  String turn(TurnRequest req);
}
