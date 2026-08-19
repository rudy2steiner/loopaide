package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.store.Stage;
import com.loopaide.store.Task;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopStatusTest {
  @Test
  void emptyTasksStayRunning() {
    Loop loop = new Loop();
    assertEquals("running", LoopStatus.derive(loop));
  }

  @Test
  void allDoneDoesNotFinishLoopWithoutF7() {
    Loop loop = new Loop();
    Task t = new Task();
    t.setId("t1");
    t.setStatus("done");
    loop.getTasks().add(t);
    assertEquals("running", LoopStatus.derive(loop));
  }

  @Test
  void f7DoneDerivesLoopDone() {
    Loop loop = new Loop();
    LoopStatus.stage(loop, "f7").setStatus("done");
    assertEquals("done", LoopStatus.derive(loop));
  }

  @Test
  void readyRequiresDependenciesDone() {
    Loop loop = new Loop();
    markDone(loop, "f1", "f2", "f3");
    Task t1 = new Task();
    t1.setId("t1");
    t1.setStatus("running");
    t1.setStage("f4");
    Task t2 = new Task();
    t2.setId("t2");
    t2.setStatus("pending");
    t2.setPrompt("go");
    t2.setStage("f4");
    t2.setDependsOn(List.of("t1"));
    loop.getTasks().addAll(List.of(t1, t2));
    assertFalse(LoopStatus.ready(t2, loop, LoopStatus.byId(loop), true));
    t1.setStatus("done");
    assertTrue(LoopStatus.ready(t2, loop, LoopStatus.byId(loop), true));
  }

  @Test
  void f5NotReadyWhileF4Unfinished() {
    Loop loop = new Loop();
    markDone(loop, "f1", "f2", "f3");
    Task t4 = new Task();
    t4.setId("t4");
    t4.setStage("f4");
    t4.setStatus("running");
    t4.setPrompt("act");
    Task t5 = new Task();
    t5.setId("t5");
    t5.setStage("f5");
    t5.setStatus("pending");
    t5.setPrompt("verify");
    loop.getTasks().addAll(List.of(t4, t5));
    assertFalse(LoopStatus.ready(t5, loop, LoopStatus.byId(loop), true));
    t4.setStatus("done");
    markDone(loop, "f4");
    assertTrue(LoopStatus.ready(t5, loop, LoopStatus.byId(loop), true));
  }

  @Test
  void noKickWithoutTrigger() {
    Loop loop = new Loop();
    markDone(loop, "f1", "f2", "f3");
    Task t = new Task();
    t.setId("t1");
    t.setStage("f4");
    t.setStatus("pending");
    t.setPrompt("go");
    loop.getTasks().add(t);
    assertFalse(LoopStatus.ready(t, loop, LoopStatus.byId(loop), false));
  }

  @Test
  void staleStageIsNotDone() {
    Loop loop = new Loop();
    markDone(loop, "f1", "f2", "f3", "f4");
    LoopStatus.stage(loop, "f4").setStale(true);
    Task t = new Task();
    t.setId("t1");
    t.setStage("f5");
    t.setStatus("pending");
    t.setPrompt("go");
    loop.getTasks().add(t);
    assertFalse(LoopStatus.ready(t, loop, LoopStatus.byId(loop), true));
    assertEquals("f4", LoopStatus.currentStage(loop));
  }

  @Test
  void currentStageIsFirstNotDoneOrStale() {
    Loop loop = new Loop();
    assertEquals("f1", LoopStatus.currentStage(loop));
    markDone(loop, "f1", "f2");
    assertEquals("f3", LoopStatus.currentStage(loop));
    LoopStatus.stage(loop, "f2").setStale(true);
    assertEquals("f2", LoopStatus.currentStage(loop));
  }

  private static void markDone(Loop loop, String... ids) {
    for (String id : ids) {
      Stage stage = LoopStatus.stage(loop, id);
      stage.setStatus("done");
      stage.setStale(false);
    }
  }
}
