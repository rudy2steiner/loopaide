package com.loopaide.workers;

import java.nio.file.Path;
import java.util.List;

public final class WorkerTypes {
  private WorkerTypes() {}

  public record Discovered(String kind, Path binary) {}

  public record SpawnSpec(List<String> argv, Path cwd) {}

  public record PtySpec(List<String> argv, Path cwd) {}

  public record SpawnRequest(String prompt, Path cwd, String cliMode, String model) {
    public SpawnRequest(String prompt, Path cwd) {
      this(prompt, cwd, null, null);
    }
  }

  public record ResumeRequest(String nativeSessionId, String prompt, Path cwd, String cliMode, String model) {
    public ResumeRequest(String nativeSessionId, String prompt, Path cwd) {
      this(nativeSessionId, prompt, cwd, null, null);
    }
  }

  public record AttachRequest(String nativeSessionId, Path cwd) {}

  public record PersistentSessionRequest(Path cwd, String model, String nativeSessionId, String mode) {
    public PersistentSessionRequest(Path cwd, String model) {
      this(cwd, model, null, null);
    }
  }

  public record StreamEvent(
      String type,
      String nativeSessionId,
      boolean terminalSuccess,
      boolean terminalFailure,
      String text) {
    public StreamEvent(String type, String nativeSessionId, boolean terminalSuccess, boolean terminalFailure) {
      this(type, nativeSessionId, terminalSuccess, terminalFailure, null);
    }
  }
}
