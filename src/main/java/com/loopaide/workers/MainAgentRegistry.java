package com.loopaide.workers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class MainAgentRegistry {
  private final Map<String, MainAgent> agents = new LinkedHashMap<>();

  public void register(MainAgent agent) {
    agents.put(agent.kind(), agent);
  }

  public MainAgent get(String kind) {
    MainAgent agent = agents.get(kind);
    if (agent == null) {
      throw new UnknownKindException("未知主 agent：" + kind + "。已注册：" + String.join("、", agents.keySet()));
    }
    return agent;
  }

  public Optional<MainAgent> find(String kind) {
    return Optional.ofNullable(agents.get(kind));
  }

  public List<MainAgent> all() {
    return List.copyOf(agents.values());
  }
}
