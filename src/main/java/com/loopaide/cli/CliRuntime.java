package com.loopaide.cli;

import com.loopaide.store.FileStore;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Test-friendly knobs for the picocli client. Production uses {@link #defaults()}. */
public final class CliRuntime {
  public URI baseUri = defaultBaseUri();
  public boolean autoStartDaemon = true;
  public Path loopHome = FileStore.defaultHome();
  public boolean tty = System.console() != null;
  public Supplier<String> readLine = CliRuntime::defaultReadLine;
  public Consumer<List<String>> startDaemon = null;
  public int watchMaxTicks = -1;
  public long watchIntervalMs = 2000L;
  public int daemonWaitTries = 150;
  public long daemonWaitMs = 200L;

  public static CliRuntime defaults() {
    return new CliRuntime();
  }

  public static URI defaultBaseUri() {
    String port = System.getenv("PORT");
    if (port == null || port.isBlank()) {
      port = "8787";
    }
    return URI.create("http://127.0.0.1:" + port.trim());
  }

  private static String defaultReadLine() {
    try {
      BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
      return reader.readLine();
    } catch (IOException e) {
      return null;
    }
  }
}
