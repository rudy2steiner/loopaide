package com.loopaide.workers;

import com.loopaide.codex.appserver.CodexClient;
import com.loopaide.codex.appserver.CodexThread;
import com.loopaide.codex.appserver.TurnHandle;
import com.loopaide.codex.appserver.TurnInput;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;

/** Adapts one Codex app-server thread to LoopAide's line-oriented session journal. */
public final class CodexAppServerSession implements PersistentSession {
  private final CodexClientManager manager;
  private final CodexClient client;
  private final CodexThread thread;
  private final BlockingQueue<QueueItem> lines = new LinkedBlockingQueue<>();
  private volatile boolean alive = true;
  private volatile TurnHandle activeTurn;

  CodexAppServerSession(CodexClientManager manager, CodexClient client, CodexThread thread) {
    this.manager = manager;
    this.client = client;
    this.thread = thread;
  }

  @Override
  public synchronized void send(String prompt) throws IOException {
    if (!alive) {
      throw new IOException("Codex app-server 会话已关闭");
    }
    TurnHandle existing = activeTurn;
    if (existing != null && !existing.completion().isDone()) {
      throw new IOException("Codex app-server 会话已有进行中的 turn");
    }
    try {
      TurnHandle started =
          thread.startTurn(
              TurnInput.text(prompt == null ? "" : prompt),
              event -> lines.offer(QueueItem.eventLine(event.raw().toString())));
      activeTurn = started;
      started
          .completion()
          .whenComplete(
              (result, failure) -> {
                if (failure == null) {
                  return;
                }
                alive = false;
                manager.invalidate(client);
                lines.offer(QueueItem.failed(unwrap(failure)));
              });
    } catch (RuntimeException failure) {
      alive = false;
      manager.invalidate(client);
      throw new IOException("无法启动 Codex app-server turn", unwrap(failure));
    }
  }

  @Override
  public String nextLine() throws IOException {
    try {
      QueueItem item = lines.take();
      if (item.failure != null) {
        throw new IOException("Codex app-server turn 失败", item.failure);
      }
      if (item.closed) {
        return null;
      }
      return item.line;
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IOException("等待 Codex app-server 输出时被中断", failure);
    }
  }

  @Override
  public boolean isAlive() {
    return alive;
  }

  @Override
  public String nativeSessionId() {
    return thread.id();
  }

  @Override
  public void interrupt() throws IOException {
    TurnHandle turn = activeTurn;
    if (turn == null || turn.completion().isDone()) {
      return;
    }
    try {
      turn.interrupt().join();
    } catch (RuntimeException failure) {
      alive = false;
      manager.invalidate(client);
      throw new IOException("无法中断 Codex app-server turn", unwrap(failure));
    }
  }

  @Override
  public void close() {
    alive = false;
    try {
      interrupt();
    } catch (IOException ignored) {
      // Closing a single thread must not stop the daemon-scoped client.
    }
    lines.offer(QueueItem.endOfSession());
  }

  private static Throwable unwrap(Throwable failure) {
    return failure instanceof CompletionException && failure.getCause() != null
        ? failure.getCause()
        : failure;
  }

  private record QueueItem(String line, Throwable failure, boolean closed) {
    static QueueItem eventLine(String line) {
      return new QueueItem(line, null, false);
    }

    static QueueItem failed(Throwable failure) {
      return new QueueItem(null, failure, false);
    }

    static QueueItem endOfSession() {
      return new QueueItem(null, null, true);
    }
  }
}
