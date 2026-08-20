package com.loopaide.workers;

import com.loopaide.codex.appserver.CodexClient;
import com.loopaide.codex.appserver.CodexThread;
import com.loopaide.codex.appserver.ThreadOptions;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Owns the one Codex app-server process shared by this LoopAide daemon. */
@Component
public final class CodexClientManager implements AutoCloseable {
  private final Supplier<CodexClient> clientFactory;
  private CodexClient client;

  public CodexClientManager() {
    this(CodexClient::start);
  }

  CodexClientManager(Supplier<CodexClient> clientFactory) {
    this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory");
  }

  /**
   * Starts and initializes the shared client early enough for callers to choose exec fallback.
   */
  public synchronized boolean available() {
    try {
      return liveClient().isAlive();
    } catch (RuntimeException failure) {
      clearClient();
      return false;
    }
  }

  CodexAppServerSession open(WorkerTypes.PersistentSessionRequest request) throws IOException {
    Objects.requireNonNull(request, "request");
    ThreadOptions options =
        ThreadOptions.builder().cwd(request.cwd()).model(blankToNull(request.model())).build();
    RuntimeException lastFailure = null;
    for (int attempt = 0; attempt < 2; attempt++) {
      CodexClient current = null;
      try {
        synchronized (this) {
          current = liveClient();
        }
        CodexThread thread =
            request.nativeSessionId() == null || request.nativeSessionId().isBlank()
                ? current.startThread(options)
                : current.resumeThread(request.nativeSessionId(), options);
        return new CodexAppServerSession(this, current, thread);
      } catch (RuntimeException failure) {
        lastFailure = failure;
        invalidate(current);
      }
    }
    throw new IOException("无法创建 Codex app-server 会话", lastFailure);
  }

  void invalidate(CodexClient failed) {
    synchronized (this) {
      if (failed != null && client != failed) {
        return;
      }
      clearClient();
    }
  }

  @Override
  @PreDestroy
  public synchronized void close() {
    clearClient();
  }

  private synchronized CodexClient currentClient() {
    if (client == null) {
      client = clientFactory.get();
    }
    return client;
  }

  private CodexClient liveClient() {
    CodexClient current = currentClient();
    if (!current.isAlive()) {
      clearClient();
      current = currentClient();
    }
    if (!current.isAlive()) {
      clearClient();
      throw new IllegalStateException("Codex app-server client is not alive");
    }
    return current;
  }

  private void clearClient() {
    CodexClient previous = client;
    client = null;
    if (previous != null) {
      try {
        previous.close();
      } catch (RuntimeException ignored) {
        // The next request should still be able to create a replacement client.
      }
    }
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
