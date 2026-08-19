package com.loopaide.daemon;

import java.nio.file.Path;

public final class DaemonLogging {
  private DaemonLogging() {}

  public static Path file(Path home) {
    return home.resolve("daemon.log").toAbsolutePath().normalize();
  }

  public static void install(Path home) {
    System.setProperty("logging.file.name", file(home).toString());
  }
}
