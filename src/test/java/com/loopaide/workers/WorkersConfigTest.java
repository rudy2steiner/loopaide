package com.loopaide.workers;

import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class WorkersConfigTest {
  @Test
  void registersCursorAndCodexAdapters() {
    WorkersConfig config = new WorkersConfig(mock(Store.class));
    assertEquals("cursor", config.subAgents().get("cursor").kind());
    assertEquals("codex", config.subAgents().get("codex").kind());
    assertEquals("cli-cursor", config.mainAgents().get("cli-cursor").kind());
    assertEquals("cli-codex", config.mainAgents().get("cli-codex").kind());
    assertNotNull(config.streamReader());
  }
}
