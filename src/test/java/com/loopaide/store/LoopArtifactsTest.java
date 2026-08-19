package com.loopaide.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopArtifactsTest {
  @TempDir Path tmp;

  @Test
  void writesEightArtifactsUnderLoopDirNotCwd() throws Exception {
    Path loopDir = tmp.resolve("loopspec").resolve("loops").resolve("abc");
    Path cwd = tmp.resolve("repo");
    Files.createDirectories(cwd);
    LoopArtifacts artifacts = new LoopArtifacts(loopDir);

    artifacts.write("goal.md", "g\n");
    artifacts.write("spec.md", "s\n");
    artifacts.write("design.md", "d\n");
    artifacts.write("tasks.md", "## t1 x\n");
    artifacts.write("trigger.json", "{\"kind\":\"manual\"}\n");
    artifacts.write("verify.md", "v\n");
    artifacts.write("decisions.md", "n\n");
    artifacts.write("exit.md", "e\n");

    assertEquals("g\n", artifacts.read("goal.md").orElseThrow());
    assertEquals("s\n", Files.readString(loopDir.resolve("spec.md")));
    assertTrue(Files.exists(loopDir.resolve("exit.md")));
    assertTrue(Files.notExists(cwd.resolve("goal.md")));
    assertTrue(Files.notExists(cwd.resolve("spec.md")));
    assertTrue(Files.notExists(cwd.resolve("tasks.md")));
  }

  @Test
  void rejectsNamesOutsideTheArtifactSet() {
    LoopArtifacts artifacts = new LoopArtifacts(tmp.resolve("loopspec").resolve("loops").resolve("abc"));
    assertThrows(StoreException.class, () -> artifacts.write("../secret.md", "no"));
    assertThrows(StoreException.class, () -> artifacts.write("state.json", "{}"));
    assertFalse(Files.exists(tmp.resolve("secret.md")));
  }

  @Test
  void formatTasksMatchesHarnessShape() {
    Task t = new Task();
    t.setId("t1");
    t.setTitle("do it");
    t.setStage("f4");
    t.setAssignee("alpha");
    t.setDependsOn(List.of("t0"));
    t.setPrompt("go\nnow");
    String md = LoopArtifacts.formatTasks(List.of(t));
    assertTrue(md.contains("## t1 do it"));
    assertTrue(md.contains("- stage: f4"));
    assertTrue(md.contains("- assignee: alpha"));
    assertTrue(md.contains("- dependsOn: t0"));
    assertTrue(md.contains("go"));
    assertTrue(md.contains("now"));
  }

  @Test
  void sevenMarkdownFilesAreAgentOwnedAndRuntimeStateIsRejected() {
    LoopArtifacts artifacts = new LoopArtifacts(tmp.resolve("loopspec").resolve("loops").resolve("abc"));
    for (String name :
        List.of(
            LoopArtifacts.GOAL,
            LoopArtifacts.SPEC,
            LoopArtifacts.DESIGN,
            LoopArtifacts.TASKS,
            LoopArtifacts.VERIFY,
            LoopArtifacts.DECISIONS,
            LoopArtifacts.EXIT)) {
      artifacts.write(name, name + "\n");
      assertEquals(name + "\n", artifacts.read(name).orElseThrow());
    }
    assertThrows(StoreException.class, () -> artifacts.write("state.json", "{}"));
    assertThrows(StoreException.class, () -> artifacts.write("events/main.ndjson", "{}"));
  }
}
