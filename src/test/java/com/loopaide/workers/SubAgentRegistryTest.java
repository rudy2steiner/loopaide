package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubAgentRegistryTest {
  @Test
  void unknownKindIsChinese() {
    SubAgentRegistry registry = new SubAgentRegistry();
    UnknownKindException ex = assertThrows(UnknownKindException.class, () -> registry.get("claude"));
    assertTrue(ex.getMessage().contains("未知"));
  }
}
