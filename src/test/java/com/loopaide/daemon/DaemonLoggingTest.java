package com.loopaide.daemon;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DaemonLoggingTest {
  @AfterEach
  void clear() {
    System.clearProperty("logging.file.name");
  }

  @Test
  void installsDaemonLogUnderLoopHome(@TempDir Path home) {
    Path expected = home.resolve("daemon.log").toAbsolutePath().normalize();
    DaemonLogging.install(home);
    assertEquals(expected.toString(), System.getProperty("logging.file.name"));
  }
}
