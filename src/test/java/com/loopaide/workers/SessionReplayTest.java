package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionReplayTest {
  @Test
  void wrapsCurrentPromptWithBoundedHistoryAndArtifactSnapshot() {
    String prompt =
        SessionReplay.wrap(
            "mode=chat\ncontinue",
            "user: hello\nassistant: hi",
            "{\"goal\":\"g\"}");

    assertTrue(prompt.contains("先前 session 不可恢复"));
    assertTrue(prompt.contains("user: hello"));
    assertTrue(prompt.contains("{\"goal\":\"g\"}"));
    assertTrue(prompt.contains("mode=chat\ncontinue"));
    assertFalse(prompt.contains("supervisor JSON"));
  }
}
