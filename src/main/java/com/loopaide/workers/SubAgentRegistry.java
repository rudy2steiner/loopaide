package com.loopaide.workers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class SubAgentRegistry {
  private final Map<String, SubAgent> agents = new LinkedHashMap<>();

  public void register(SubAgent agent) {
    agents.put(agent.kind(), agent);
  }

  public SubAgent get(String kind) {
    SubAgent agent = agents.get(kind);
    if (agent == null) {
      throw new UnknownKindException("未知 subagent：" + kind + "。已注册：" + String.join("、", agents.keySet()));
    }
    return agent;
  }

  public Optional<SubAgent> find(String kind) {
    return Optional.ofNullable(agents.get(kind));
  }

  public List<SubAgent> all() {
    return List.copyOf(agents.values());
  }
}
