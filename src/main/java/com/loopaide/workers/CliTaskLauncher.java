package com.loopaide.workers;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/** Starts adapter argv, binds from the first session id, then keeps reading until exit. */
@Component
public final class CliTaskLauncher implements TaskLauncher {
  private static final long DEFAULT_BIND_MS = 60_000L;

  private final StreamReader reader;
  private final ExecutorService pool =
      Executors.newCachedThreadPool(
          r -> {
            Thread t = new Thread(r, "loopaide-task");
            t.setDaemon(true);
            return t;
          });

  public CliTaskLauncher(StreamReader reader) {
    this.reader = reader;
  }

  @Override
  public Optional<Started> launch(
      SubAgent agent, WorkerTypes.SpawnSpec spec, String loopId, String taskId, Listener listener) {
    if (spec == null || spec.argv() == null || spec.argv().isEmpty()) {
      throw new WorkerException("任务启动参数为空");
    }
    ProcessBuilder pb = new ProcessBuilder(spec.argv());
    if (spec.cwd() != null) {
      pb.directory(spec.cwd().toFile());
    }
    pb.redirectErrorStream(true);
    Process process;
    try {
      process = pb.start();
      process.getOutputStream().close();
    } catch (IOException e) {
      throw new WorkerException("拉起任务失败", e);
    }
    long pid = process.pid();
    CountDownLatch bound = new CountDownLatch(1);
    AtomicReference<String> workerId = new AtomicReference<>();
    AtomicBoolean termOk = new AtomicBoolean();
    AtomicBoolean termFail = new AtomicBoolean();
    pool.submit(
        () -> {
          try {
            reader.consume(
                process.getInputStream(),
                agent,
                loopId,
                taskId,
                event -> {
                  if (event.nativeSessionId() != null && !event.nativeSessionId().isBlank()) {
                    workerId.compareAndSet(null, agent.formatWorkerId(event.nativeSessionId()));
                    bound.countDown();
                  }
                  if (event.terminalSuccess()) {
                    termOk.set(true);
                  }
                  if (event.terminalFailure()) {
                    termFail.set(true);
                  }
                  if (listener != null) {
                    listener.onEvent(event, workerId.get(), pid);
                  }
                });
            int code = process.waitFor();
            if (listener != null) {
              listener.onExit(code, termOk.get(), termFail.get(), pid);
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (listener != null) {
              listener.onExit(1, false, true, pid);
            }
          } catch (RuntimeException e) {
            if (listener != null) {
              listener.onExit(1, false, true, pid);
            }
          }
        });
    try {
      if (!bound.await(bindMs(), TimeUnit.MILLISECONDS) || workerId.get() == null) {
        process.destroyForcibly();
        throw new WorkerException("任务未能绑定 session");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
      throw new WorkerException("任务启动被中断", e);
    }
    return Optional.of(new Started(pid, workerId.get()));
  }

  private static long bindMs() {
    String raw = System.getenv("LOOP_BIND_MS");
    if (raw == null || raw.isBlank()) {
      return DEFAULT_BIND_MS;
    }
    try {
      return Long.parseLong(raw.trim());
    } catch (NumberFormatException e) {
      return DEFAULT_BIND_MS;
    }
  }
}
