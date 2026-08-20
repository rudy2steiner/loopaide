package com.loopaide.workers;

import com.loopaide.store.Store;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public final class WorkersConfig {
  private final SubAgentRegistry subAgents;
  private final MainAgentRegistry mainAgents;
  private final StreamReader streamReader;

  public WorkersConfig(Store store) {
    this(store, new StreamReader(store), new CodexClientManager());
  }

  public WorkersConfig(Store store, StreamReader streamReader) {
    this(store, streamReader, new CodexClientManager());
  }

  @Autowired
  public WorkersConfig(Store store, StreamReader streamReader, CodexClientManager clientManager) {
    CursorSubAgent cursor = new CursorSubAgent();
    CodexSubAgent codex = new CodexSubAgent(clientManager);
    QoderCliSubAgent qodercli = new QoderCliSubAgent();
    this.streamReader = streamReader;
    this.subAgents = new SubAgentRegistry();
    this.subAgents.register(cursor);
    this.subAgents.register(codex);
    this.subAgents.register(qodercli);
    this.mainAgents = new MainAgentRegistry();
    this.mainAgents.register(new CliCursorMainAgent(cursor, streamReader, store));
    this.mainAgents.register(new CliCodexMainAgent(codex, streamReader, store));
    this.mainAgents.register(new CliQoderMainAgent(qodercli, streamReader, store));
  }

  public SubAgentRegistry subAgents() {
    return subAgents;
  }

  public MainAgentRegistry mainAgents() {
    return mainAgents;
  }

  public StreamReader streamReader() {
    return streamReader;
  }
}
