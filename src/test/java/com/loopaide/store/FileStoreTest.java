package com.loopaide.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileStoreTest {
  @TempDir Path tmp;

  @Test
  void namedCreateUsesNameAndWorkspace() throws Exception {
    Path home = tmp.resolve("home");
    Path workspace = tmp.resolve("repo");
    Files.createDirectories(workspace);
    FileStore store = new FileStore(home, tmp.resolve("daemon"));

    Loop loop =
        store.create(
            "domain-watch",
            "巡检域名",
            workspace.toString(),
            "cursor",
            "cli-cursor",
            "/bin/agent",
            "codex");

    assertEquals("domain-watch", loop.getId());
    assertEquals(workspace.toAbsolutePath().normalize().toString(), loop.getWorkspace());
    assertTrue(
        Files.isRegularFile(
            workspace.resolve("loopspec/loops/domain-watch/goal.md")));
  }

  @Test
  void namedCreateRejectsInvalidAndDuplicateNames() throws Exception {
    Path workspace = tmp.resolve("repo");
    Files.createDirectories(workspace);
    FileStore store = new FileStore(tmp.resolve("home"), tmp.resolve("daemon"));

    assertThrows(
        StoreException.class,
        () ->
            store.create(
                "588ec6e4",
                "g",
                workspace.toString(),
                "cursor",
                "cli-cursor",
                "/bin/agent",
                "codex"));
    assertThrows(
        StoreException.class,
        () ->
            store.create(
                "Domain Watch",
                "g",
                workspace.toString(),
                "cursor",
                "cli-cursor",
                "/bin/agent",
                "codex"));

    store.create(
        "domain-watch",
        "g",
        workspace.toString(),
        "cursor",
        "cli-cursor",
        "/bin/agent",
        "codex");
    assertThrows(
        StoreException.class,
        () ->
            store.create(
                "domain-watch",
                "again",
                workspace.toString(),
                "cursor",
                "cli-cursor",
                "/bin/agent",
                "codex"));
    store.archive("domain-watch");
    assertThrows(
        StoreException.class,
        () ->
            store.create(
                "domain-watch",
                "after archive",
                workspace.toString(),
                "cursor",
                "cli-cursor",
                "/bin/agent",
                "codex"));
  }

  @Test
  void createAndPutAreVisible() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("补测试", "cursor", "cli-cursor", "/bin/agent", "codex");
    assertTrue(store.currentId().isPresent());
    assertEquals(loop.getId(), store.currentId().orElseThrow());

    loop.setNotes("ok");
    store.put(loop);
    assertEquals("ok", store.get(loop.getId()).orElseThrow().getNotes());
    assertEquals(1, store.listLoops().size());
  }

  @Test
  void concurrentAddsSurvive() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("g", "cursor", "cli-cursor", "/bin/agent", "codex");
    Task a = new Task();
    a.setId("t1");
    a.setTitle("one");
    loop.getTasks().add(a);
    store.put(loop);

    Loop again = store.get(loop.getId()).orElseThrow();
    Task b = new Task();
    b.setId("t2");
    b.setTitle("two");
    again.getTasks().add(b);
    store.put(again);

    assertEquals(2, store.get(loop.getId()).orElseThrow().getTasks().size());
  }

  @Test
  void putDoesNotDowngradeTerminalTask() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("g", "alpha", "alpha", "/bin/a", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("one");
    t.setStatus("done");
    t.setLastEvent("done");
    t.setWorkerId("alpha:s1");
    loop.getTasks().add(t);
    store.put(loop);

    Loop stale = store.get(loop.getId()).orElseThrow();
    stale.getTasks().getFirst().setStatus("running");
    stale.getTasks().getFirst().setLastEvent("tool");
    store.put(stale);

    Task saved = store.get(loop.getId()).orElseThrow().getTasks().getFirst();
    assertEquals("done", saved.getStatus());
    assertEquals("done", saved.getLastEvent());
    assertEquals("alpha:s1", saved.getWorkerId());
  }

  @Test
  void readLogReturnsAppendedLines() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("g", "alpha", "alpha", "/bin/a", "beta");
    store.appendLog(loop.getId(), "t1", "{\"type\":\"assistant\"}");
    List<String> lines = store.readLog(loop.getId(), "t1");
    assertEquals(1, lines.size());
    assertTrue(lines.getFirst().contains("assistant"));
    assertTrue(store.readLog(loop.getId(), "missing").isEmpty());
  }

  @Test
  void createStartsWithSevenPendingStagesAndRoundOne() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("补登录", "cursor", "cli-cursor", "/bin/agent", "codex");

    assertEquals(1, loop.getRound());
    assertStageSkeleton(loop.getStages());

    Loop loaded = store.get(loop.getId()).orElseThrow();
    assertEquals(1, loaded.getRound());
    assertStageSkeleton(loaded.getStages());
    assertTrue(loaded.getTasks().isEmpty());
  }

  @Test
  void createWritesGoalMdWithoutTriggerAt() throws Exception {
    FileStore store = new FileStore(tmp);
    Path cwd = tmp.resolve("repo");
    Files.createDirectories(cwd);

    Loop loop = store.create("补登录", "cursor", "cli-cursor", "/bin/agent", "codex");
    Path dir = FileStore.loopsRoot(tmp).resolve(loop.getId());

    String goalMd = Files.readString(dir.resolve("goal.md"));
    assertTrue(goalMd.contains("补登录"));
    assertFalse(goalMd.contains("成功标准"));
    assertFalse(goalMd.contains("C1"));

    Path trigger = dir.resolve("trigger.json");
    if (Files.exists(trigger)) {
      JsonNode node = new ObjectMapper().readTree(trigger.toFile());
      assertTrue(node.path("at").asText("").isBlank());
    }

    assertTrue(Files.notExists(cwd.resolve("goal.md")));
    assertTrue(Files.notExists(cwd.resolve("trigger.json")));
  }

  @Test
  void createLandsInWorkspaceLoopspecNotStoreHome() throws Exception {
    Path home = tmp.resolve("home");
    Path ws = tmp.resolve("repo");
    Files.createDirectories(ws);
    FileStore store = new FileStore(home, ws);
    Loop loop = store.create("补登录", "cursor", "cli-cursor", "/bin/agent", "codex");
    Path dir = FileStore.loopsRoot(ws).resolve(loop.getId());
    assertTrue(Files.isRegularFile(dir.resolve("goal.md")));
    assertTrue(Files.readString(dir.resolve("goal.md")).contains("补登录"));
    assertTrue(Files.notExists(FileStore.loopsRoot(home).resolve(loop.getId())));
    assertTrue(Files.notExists(ws.resolve("goal.md")));
  }

  @Test
  void stagesRoundTripThroughStateJson() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("g", "cursor", "cli-cursor", "/bin/agent", "codex");
    loop.getStages().get(0).setStatus("done");
    loop.getStages().get(2).setStale(true);
    loop.setRound(2);
    store.put(loop);

    Loop loaded = store.get(loop.getId()).orElseThrow();
    assertEquals(2, loaded.getRound());
    assertEquals("done", loaded.getStages().get(0).getStatus());
    assertFalse(loaded.getStages().get(2).isStale());
    assertEquals("pending", loaded.getStages().get(1).getStatus());
  }

  @Test
  void staleAfterTriggerRoundTrips() {
    FileStore store = new FileStore(tmp);
    Loop loop = store.create("g", "cursor", "cli-cursor", "/bin/agent", "codex");
    store.artifacts(loop.getId()).writeTrigger("manual", "2026-08-18T00:00:00Z", "apply");
    loop.getStages().get(2).setStale(true);
    store.put(loop);

    Loop loaded = store.get(loop.getId()).orElseThrow();
    assertTrue(loaded.getStages().get(2).isStale());
  }

  @Test
  void legacyLoopBackfillsStagesRoundAndTaskStage() throws Exception {
    String id = "oldloop1";
    Path dir = tmp.resolve("loops").resolve(id);
    Files.createDirectories(dir);
    Files.writeString(
        dir.resolve("state.json"),
        """
        {
          "id": "oldloop1",
          "goal": "修登录",
          "createdAt": "2024-01-01T00:00:00Z",
          "status": "running",
          "tasks": [
            {"id": "t1", "title": "do it", "prompt": "go", "assignee": "alpha", "status": "pending"}
          ]
        }
        """);

    FileStore store = new FileStore(tmp);
    Loop loop = store.get(id).orElseThrow();
    Path moved = FileStore.loopsRoot(tmp).resolve(id);
    assertTrue(Files.isDirectory(moved));
    assertTrue(Files.notExists(dir) || !Files.isDirectory(dir));

    assertEquals(1, loop.getRound());
    assertEquals(7, loop.getStages().size());
    assertEquals("done", loop.getStages().get(0).getStatus());
    assertEquals("done", loop.getStages().get(1).getStatus());
    assertEquals("done", loop.getStages().get(2).getStatus());
    assertEquals("pending", loop.getStages().get(3).getStatus());
    assertEquals("f4", loop.getTasks().getFirst().getStage());
    assertEquals("pending", loop.getTasks().getFirst().getStatus());
  }

  @Test
  void legacyLoopWithGoalPrefillsGoalAndTreatsTriggerAsFired() throws Exception {
    String id = "oldloop2";
    Path dir = tmp.resolve("loops").resolve(id);
    Files.createDirectories(dir);
    Files.writeString(
        dir.resolve("state.json"),
        """
        {
          "id": "oldloop2",
          "goal": "修登录",
          "createdAt": "2024-01-01T00:00:00Z",
          "status": "running",
          "tasks": []
        }
        """);

    FileStore store = new FileStore(tmp);
    store.get(id).orElseThrow();
    Path moved = FileStore.loopsRoot(tmp).resolve(id);

    assertTrue(Files.readString(moved.resolve("goal.md")).contains("修登录"));
    JsonNode trigger = new ObjectMapper().readTree(moved.resolve("trigger.json").toFile());
    assertEquals("manual", trigger.path("kind").asText());
    assertEquals("2024-01-01T00:00:00Z", trigger.path("at").asText());
    assertEquals("migrate", trigger.path("by").asText());
  }

  @Test
  void legacyDiscoversAndTasksMigrate() throws Exception {
    String id = "oldloop3";
    Path dir = tmp.resolve("loops").resolve(id);
    Files.createDirectories(dir);
    Files.writeString(
        dir.resolve("state.json"),
        """
        {
          "id": "oldloop3",
          "goal": "修登录",
          "createdAt": "2024-01-01T00:00:00Z",
          "status": "running",
          "tasks": [
            {
              "id": "t1",
              "title": "do it",
              "prompt": "go\\nnow",
              "assignee": "alpha",
              "dependsOn": ["t0"],
              "status": "pending"
            }
          ]
        }
        """);
    Files.writeString(dir.resolve("discover.md"), "old design notes");

    FileStore store = new FileStore(tmp);
    store.get(id).orElseThrow();
    Path moved = FileStore.loopsRoot(tmp).resolve(id);

    assertTrue(Files.exists(moved.resolve("design.md")));
    assertFalse(Files.exists(moved.resolve("discover.md")));
    assertEquals("old design notes", Files.readString(moved.resolve("design.md")));

    String tasksMd = Files.readString(moved.resolve("tasks.md"));
    assertTrue(tasksMd.contains("## t1 do it"));
    assertTrue(tasksMd.contains("- stage: f4"));
    assertTrue(tasksMd.contains("- assignee: alpha"));
    assertTrue(tasksMd.contains("- dependsOn: t0"));
    assertTrue(tasksMd.contains("go"));
  }

  @Test
  void defaultHomeUsesLoopHomeEnvWhenSet() throws Exception {
    Path override = Files.createDirectories(tmp.resolve("from-env"));
    assertEquals(override, probeDefaultHome(tmp.resolve("unused-home"), override.toString()));
  }

  @Test
  void defaultHomeUsesLoopaideWhenPresentAndLoopHomeUnset() throws Exception {
    Path userHome = tmp.resolve("user");
    Path loopaide = Files.createDirectories(userHome.resolve(".loopaide"));
    assertEquals(loopaide, probeDefaultHome(userHome, null));
  }

  @Test
  void defaultHomeUsesLegacyLoopWhenLoopaideMissingAndLoopHomeUnset() throws Exception {
    Path userHome = tmp.resolve("user");
    Path legacy = Files.createDirectories(userHome.resolve(".loop"));
    assertEquals(legacy, probeDefaultHome(userHome, null));
  }

  @Test
  void legacyGoalMdCriteriaSplitIntoSpec() throws Exception {
    String id = "oldloop4";
    Path dir = tmp.resolve("loops").resolve(id);
    Files.createDirectories(dir);
    Files.writeString(
        dir.resolve("state.json"),
        """
        {
          "id": "oldloop4",
          "goal": "修登录",
          "createdAt": "2024-01-01T00:00:00Z",
          "status": "running"
        }
        """);
    Files.writeString(dir.resolve("goal.md"), "修登录\n\n## 成功标准\n- 能登录\n");

    FileStore store = new FileStore(tmp);
    store.get(id).orElseThrow();
    Path moved = FileStore.loopsRoot(tmp).resolve(id);

    String goal = Files.readString(moved.resolve("goal.md"));
    String spec = Files.readString(moved.resolve("spec.md"));
    assertTrue(goal.contains("修登录"));
    assertFalse(goal.contains("成功标准"));
    assertTrue(spec.contains("能登录"));
  }

  private static Path probeDefaultHome(Path userHome, String loopHomeOrNull) throws Exception {
    String java = ProcessHandle.current().info().command().orElse("java");
    ProcessBuilder pb =
        new ProcessBuilder(
            java,
            "-cp",
            testClasspath(),
            "-Duser.home=" + userHome.toAbsolutePath(),
            DefaultHomeMain.class.getName());
    if (loopHomeOrNull == null) {
      pb.environment().remove("LOOP_HOME");
    } else {
      pb.environment().put("LOOP_HOME", loopHomeOrNull);
    }
    pb.redirectErrorStream(true);
    Process proc = pb.start();
    String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, proc.waitFor(), out);
    return Path.of(out.trim());
  }

  private static String testClasspath() {
    String surefire = System.getProperty("surefire.test.class.path");
    if (surefire != null && !surefire.isBlank()) {
      return surefire;
    }
    return System.getProperty("java.class.path");
  }

  public static final class DefaultHomeMain {
    public static void main(String[] args) {
      System.out.print(FileStore.defaultHome());
    }
  }

  private static void assertStageSkeleton(List<Stage> stages) {
    List<String> ids = List.of("f1", "f2", "f3", "f4", "f5", "f6", "f7");
    assertEquals(7, stages.size());
    IntStream.range(0, 7)
        .forEach(
            i -> {
              assertEquals(ids.get(i), stages.get(i).getId());
              assertEquals("pending", stages.get(i).getStatus());
              assertFalse(stages.get(i).isStale());
            });
  }
}
