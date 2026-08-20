package com.loopaide.workers;

import com.loopaide.store.Store;

import java.util.Optional;

public final class CliQoderMainAgent implements MainAgent {
  private final QoderCliSubAgent transport;
  private final StreamReader reader;
  private final Store store;

  public CliQoderMainAgent(QoderCliSubAgent transport, StreamReader reader, Store store) {
    this.transport = transport;
    this.reader = reader;
    this.store = store;
  }

  @Override
  public String kind() {
    return "cli-qodercli";
  }

  @Override
  public Optional<WorkerTypes.Discovered> discover() {
    return transport.discover().map(d -> new WorkerTypes.Discovered(kind(), d.binary()));
  }

  @Override
  public boolean supportsPty() {
    return true;
  }

  @Override
  public String turn(TurnRequest req) {
    return CliMainSupport.turn(req, transport, reader, store);
  }
}
