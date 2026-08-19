package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Task;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArtifactSyncTest {
  @TempDir Path tmp;

  @Test
  void snapshotsAllSevenMarkdownArtifactsAndSyncsGoal() {
    LoopArtifacts artifacts = artifacts();
    artifacts.write(LoopArtifacts.GOAL, "\n  Ship direct Markdown orchestration  \nwhy\n");
    artifacts.write(LoopArtifacts.SPEC, "- C1: pass\n");
    artifacts.write(LoopArtifacts.DESIGN, "无需 Act\n");
    artifacts.write(LoopArtifacts.TASKS, "");
    artifacts.write(LoopArtifacts.VERIFY, "verified\n");
    artifacts.write(LoopArtifacts.DECISIONS, "decision\n");
    artifacts.write(LoopArtifacts.EXIT, "exit\n");
    Loop loop = loop();

    ArtifactSync sync = new ArtifactSync(artifacts);
    ArtifactSync.Snapshot before = sync.snapshot();
    ArtifactSync.Result result = sync.synchronize(loop, before);

    assertEquals("Ship direct Markdown orchestration", loop.getGoal());
    assertTrue(result.goalChanged());
    assertFalse(result.specChanged());
    assertEquals(
        Set.of("goal.md", "spec.md", "design.md", "tasks.md", "verify.md", "decisions.md", "exit.md"),
        result.files().contents().keySet());
    assertEquals("verified\n", result.files().content(LoopArtifacts.VERIFY));

    artifacts.write(LoopArtifacts.SPEC, "- C1: changed\n");
    ArtifactSync.Result changed = sync.synchronize(loop, result.files());
    assertFalse(changed.goalChanged());
    assertTrue(changed.specChanged());
  }

  @Test
  void validatesAndAppliesTheSameCapturedSnapshotWhenDiskChanges() {
    String capturedTasks =
        """
        ## t1 Captured
        - stage: f4
        - assignee: alpha
        - dependsOn:
        - prompt:
          captured prompt
        """;
    LoopArtifacts artifacts = readyArtifacts(capturedTasks);
    ArtifactSync sync = new ArtifactSync(artifacts);
    ArtifactSync.Snapshot captured = sync.snapshot();
    artifacts.write(LoopArtifacts.TASKS, "not a task graph");
    Loop loop = loop();

    ArtifactSync.Result result = sync.synchronize(loop, null, captured);

    assertTrue(result.status().applyReady());
    assertEquals(List.of("t1"), loop.getTasks().stream().map(Task::getId).toList());
    assertEquals("captured prompt", loop.getTasks().getFirst().getPrompt());
    assertEquals(capturedTasks, result.files().content(LoopArtifacts.TASKS));
    assertEquals("not a task graph", artifacts.read(LoopArtifacts.TASKS).orElseThrow());
  }

  @Test
  void clearingGoalMarkdownClearsRuntimeGoal() {
    LoopArtifacts artifacts = readyArtifacts("");
    artifacts.write(LoopArtifacts.DESIGN, "无需 Act\n");
    artifacts.write(LoopArtifacts.GOAL, "");
    Loop loop = loop();

    ArtifactSync.Result result = new ArtifactSync(artifacts).synchronize(loop, null);

    assertEquals("", loop.getGoal());
    assertTrue(result.goalChanged());
    assertTrue(result.status().gaps().stream().anyMatch(g -> "missing_goal".equals(g.code())));
  }

  @Test
  void reconcilesStructureWhilePreservingRuntimeAndRemovingOnlyNeverStartedTasks() {
    LoopArtifacts artifacts = readyArtifacts(
        """
        ## t1 Revised
        - stage: f5
        - assignee: beta
        - dependsOn:
        - prompt:
          revised prompt

        ## t3 New
        - stage: f4
        - assignee: alpha
        - dependsOn: t1
        - prompt:
          new prompt
        """);
    Loop loop = loop();
    Task active = task("t1", "Old", "old prompt");
    active.setWorkerId("alpha:session");
    active.setPid(42L);
    active.setStatus("running");
    active.setControl("human");
    active.setLastEvent("tool");
    active.setUpdatedAt("2026-08-18T00:00:00Z");
    active.getQueue().add("queued");
    Task removable = task("t2", "Remove", "remove");
    loop.getTasks().addAll(List.of(active, removable));

    ArtifactSync.Result result = new ArtifactSync(artifacts).synchronize(loop, null);

    assertTrue(result.status().applyReady());
    assertEquals(List.of("t1", "t3"), loop.getTasks().stream().map(Task::getId).toList());
    assertSame(active, loop.getTasks().getFirst());
    assertEquals("Revised", active.getTitle());
    assertEquals("f5", active.getStage());
    assertEquals("beta", active.getAssignee());
    assertEquals("revised prompt", active.getPrompt());
    assertEquals("alpha:session", active.getWorkerId());
    assertEquals(42L, active.getPid());
    assertEquals("running", active.getStatus());
    assertEquals("human", active.getControl());
    assertEquals(List.of("queued"), active.getQueue());
    assertEquals("old prompt", result.beforeTaskPrompts().get("t1"));
    assertEquals("revised prompt", result.afterTaskPrompts().get("t1"));
    assertEquals(Set.of("t3"), result.newTaskIds());
  }

  @Test
  void preservesOmittedTaskWithRuntimeHistoryAndReportsConflict() {
    LoopArtifacts artifacts = readyArtifacts(
        """
        ## t2 Kept
        - stage: f4
        - assignee: alpha
        - dependsOn:
        - prompt:
          keep
        """);
    Loop loop = loop();
    Task historical = task("t1", "Historical", "old");
    historical.setStatus("done");
    historical.setWorkerId("alpha:past");
    loop.getTasks().add(historical);

    ArtifactSync.Result result = new ArtifactSync(artifacts).synchronize(loop, null);

    assertEquals(List.of("t2", "t1"), loop.getTasks().stream().map(Task::getId).toList());
    assertEquals("done", loop.getTasks().getLast().getStatus());
    assertFalse(result.status().applyReady());
    assertTrue(result.status().gaps().stream().anyMatch(g -> "task_removal_conflict".equals(g.code())));
  }

  @Test
  void invalidDeclarativeTasksNeverPartiallyMutateRuntimeTasks() {
    for (String invalid : List.of(
        "not a task graph",
        """
        ## t1 One
        - stage: f4
        - assignee: alpha
        - dependsOn:
        - prompt:
          one
        ## t1 Duplicate
        - stage: f4
        - assignee: alpha
        - dependsOn:
        - prompt:
          two
        """,
        """
        ## t1 One
        - stage: f4
        - assignee: alpha
        - dependsOn: t2
        - prompt:
          changed
        ## t2 Two
        - stage: f4
        - assignee: alpha
        - dependsOn: t1
        - prompt:
          two
        """,
        """
        ## t1 One
        - stage: f4
        - assignee:
        - dependsOn:
        - prompt:
        """)) {
      Loop loop = loop();
      Task original = task("t1", "Original", "original prompt");
      loop.getTasks().add(original);
      LoopArtifacts artifacts = readyArtifacts(invalid);

      ArtifactSync.Result result = new ArtifactSync(artifacts).synchronize(loop, null);

      assertFalse(result.status().applyReady(), invalid);
      assertEquals(1, loop.getTasks().size(), invalid);
      assertSame(original, loop.getTasks().getFirst(), invalid);
      assertEquals("Original", original.getTitle(), invalid);
      assertEquals("original prompt", original.getPrompt(), invalid);
    }
  }

  private LoopArtifacts artifacts() {
    return new LoopArtifacts(tmp.resolve("loopspec/loops/test"));
  }

  private LoopArtifacts readyArtifacts(String tasks) {
    LoopArtifacts artifacts = artifacts();
    artifacts.write(LoopArtifacts.GOAL, "Goal\n");
    artifacts.write(LoopArtifacts.SPEC, "- C1: pass\n");
    artifacts.write(LoopArtifacts.DESIGN, "Design\n");
    artifacts.write(LoopArtifacts.TASKS, tasks);
    return artifacts;
  }

  private static Loop loop() {
    Loop loop = new Loop();
    loop.setId("test");
    loop.setGoal("Old goal");
    loop.setWorkspace("/workspace");
    return loop;
  }

  private static Task task(String id, String title, String prompt) {
    Task task = new Task();
    task.setId(id);
    task.setTitle(title);
    task.setStage("f4");
    task.setAssignee("alpha");
    task.setPrompt(prompt);
    task.setStatus("pending");
    task.setControl("harness");
    return task;
  }
}
