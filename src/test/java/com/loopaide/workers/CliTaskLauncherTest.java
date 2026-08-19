package com.loopaide.workers;

import com.loopaide.store.FileStore;
import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliTaskLauncherTest {
  @TempDir Path tmp;

  @Test
  void bindsFromStdoutThenSignalsExit() throws Exception {
    Store store = new FileStore(tmp);
    CliTaskLauncher launcher = new CliTaskLauncher(new StreamReader(store));
    CursorSubAgent agent = new CursorSubAgent("/none");
    String script =
        "printf '%s\\n' "
            + "'{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"abc\"}' "
            + "'{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}'";
    CountDownLatch exited = new CountDownLatch(1);
    AtomicInteger code = new AtomicInteger(-1);
    var started =
        launcher.launch(
            agent,
            new WorkerTypes.SpawnSpec(List.of("sh", "-c", script), tmp),
            "L1",
            "t1",
            new TaskLauncher.Listener() {
              @Override
              public void onEvent(WorkerTypes.StreamEvent event, String workerId, long pid) {}

              @Override
              public void onExit(int exitCode, boolean terminalSuccess, boolean terminalFailure, long pid) {
                code.set(exitCode);
                exited.countDown();
              }
            });
    assertTrue(started.isPresent());
    assertEquals("cursor:abc", started.get().workerId());
    assertTrue(exited.await(5, TimeUnit.SECONDS));
    assertEquals(0, code.get());
  }
}
