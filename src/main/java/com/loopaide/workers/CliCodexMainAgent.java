package com.loopaide.workers;

import com.loopaide.store.Store;

import java.util.Optional;

public final class CliCodexMainAgent implements MainAgent {
  private final CodexSubAgent transport;
  private final StreamReader reader;
  private final Store store;

  public CliCodexMainAgent(CodexSubAgent transport, StreamReader reader, Store store) {
    this.transport = transport;
    this.reader = reader;
    this.store = store;
  }

  @Override
  public String kind() {
    return "cli-codex";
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
