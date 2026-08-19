package com.loopaide.orchestrator;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.loopaide.store.FileStore;
import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Store;
import com.loopaide.store.Task;
import com.loopaide.workers.CliTaskLauncher;
import com.loopaide.workers.LiveMainTurns;
import com.loopaide.workers.MainAgent;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.StreamReader;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.SupervisorTurn;
import com.loopaide.workers.TaskLauncher;
import com.loopaide.workers.TurnRequest;
import com.loopaide.workers.WorkerTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultLoopServiceTest {
  @TempDir Path tmp;

  private Store store;
  private FakeSubAgent alpha;
  private FakeSubAgent beta;
  private FakeMainAgent main;
  private DefaultLoopService service;

  @BeforeEach
  void setUp() {
    store = new FileStore(tmp);
    alpha = new FakeSubAgent("alpha");
    beta = new FakeSubAgent("beta");
    main = new FakeMainAgent("alpha", store);
    SubAgentRegistry subs = new SubAgentRegistry();
    subs.register(alpha);
    subs.register(beta);
    MainAgentRegistry mains = new MainAgentRegistry();
    mains.register(main);
    service = new DefaultLoopService(store, subs, mains);
  }

  @Test
  void planKeepsLoopStateUnchangedByPlainTextReply() {
    main.turns.add("plan reply");

    Loop loop = service.plan("正交两摊", false, "alpha");

    assertEquals("正交两摊", loop.getGoal());
    assertEquals(List.of(), loop.getTasks());
    assertEquals(0, alpha.spawns.size());
    assertEquals(0, beta.spawns.size());
    assertTrue(store.artifacts(loop.getId()).triggerAt().isEmpty());
    assertTrue(
        main.requests.getFirst().extraSystemPrompt() == null
            || main.requests.getFirst().extraSystemPrompt().isBlank());
    assertEquals(1, main.turnCount.get());
    assertEquals("plan", main.requests.getFirst().mode());
    for (String id : List.of("f3", "f4", "f5", "f6", "f7")) {
      assertFalse(LoopStatus.stage(loop, id).isStale(), id);
    }
  }

  @Test
  void planAndReplyCreatesLoopAndRunsMainOnce() {
    main.turns.add("Did you mean jo?");

    String reply = service.planAndReply("jo", false, "alpha");

    assertEquals("Did you mean jo?", reply);
    assertEquals(1, main.turnCount.get());
    assertEquals("jo", store.get(store.currentId().orElseThrow()).orElseThrow().getGoal());
  }

  @Test
  void mainAgentDirectMarkdownWritesUpdateGoalAndTasksWithoutBeingOverwritten() {
    String tasks =
        """
        ## t1 Direct task
        - stage: f4
        - assignee: beta
        - dependsOn:
        - prompt:
          implement directly declared work
        """;
    main.onTurn =
        req -> {
          LoopArtifacts artifacts = store.artifacts(req.loopId());
          artifacts.write(LoopArtifacts.GOAL, "\nDirect disk goal\nwhy\n");
          artifacts.write(LoopArtifacts.SPEC, "- C1: direct write is synchronized\n");
          artifacts.write(LoopArtifacts.DESIGN, "Direct design\n");
          artifacts.write(LoopArtifacts.TASKS, tasks);
          artifacts.write(LoopArtifacts.VERIFY, "untouched verify\n");
          artifacts.write(LoopArtifacts.DECISIONS, "untouched decisions\n");
          artifacts.write(LoopArtifacts.EXIT, "untouched exit\n");
        };
    main.turns.add("plain assistant reply");

    Loop loop = service.plan("Initial goal", false, "alpha");

    assertEquals("Direct disk goal", loop.getGoal());
    assertEquals(List.of("t1"), loop.getTasks().stream().map(Task::getId).toList());
    assertEquals("implement directly declared work", task(loop, "t1").getPrompt());
    assertEquals(tasks, store.artifacts(loop.getId()).read(LoopArtifacts.TASKS).orElseThrow());
    assertEquals(
        "untouched verify\n",
        store.artifacts(loop.getId()).read(LoopArtifacts.VERIFY).orElseThrow());
  }

  @Test
  void invalidMainAgentTasksFileDoesNotCorruptRuntimeTasks() {
    Loop created = service.plan("Keep runtime", false, "alpha");
    Loop seeded =
        service.applyTurn(
            created.getId(), supervisorTurn(task("t1", "alpha", "original prompt", List.of())));
    assertEquals("original prompt", task(seeded, "t1").getPrompt());
    main.onTurn =
        req -> store.artifacts(req.loopId()).write(
            LoopArtifacts.TASKS,
            """
            ## t1 Corrupted
            - stage: f4
            - assignee:
            - dependsOn:
            - prompt:
            """);

    service.chat(created.getId(), "update it");

    Loop after = store.get(created.getId()).orElseThrow();
    assertEquals(1, after.getTasks().size());
    assertEquals("t1", after.getTasks().getFirst().getId());
    assertEquals("t1", after.getTasks().getFirst().getTitle());
    assertEquals("original prompt", after.getTasks().getFirst().getPrompt());
    SpecStatus status = service.specStatus(created.getId());
    assertFalse(status.applyReady());
    assertTrue(status.gaps().stream().anyMatch(g -> "missing_assignee".equals(g.code())));
  }

  @Test
  void mainDeclaredPendingTaskKicksWithoutApplyThenLaterDeclarationsKickReady() {
    main.onTurn =
        req -> {
          LoopArtifacts artifacts = store.artifacts(req.loopId());
          artifacts.write(LoopArtifacts.SPEC, "- C1: pass\n");
          artifacts.write(LoopArtifacts.DESIGN, "Design\n");
          artifacts.write(
              LoopArtifacts.TASKS,
              taskMarkdown("t1", "First", "alpha", "first prompt"));
        };

    Loop planned = service.plan("Dispatch declarations", false, "alpha");

    assertEquals("running", task(planned, "t1").getStatus());
    assertEquals(1, alpha.spawns.size());

    service.done(planned.getId(), "t1");
    main.onTurn =
        req ->
            store
                .artifacts(req.loopId())
                .write(
                    LoopArtifacts.TASKS,
                    taskMarkdown("t1", "First", "alpha", "first prompt")
                        + "\n"
                        + taskMarkdown("t2", "Second", "alpha", "second prompt"));

    service.chat(planned.getId(), "declare follow-up");

    Loop after = store.get(planned.getId()).orElseThrow();
    assertEquals("running", task(after, "t2").getStatus());
    assertEquals(2, alpha.spawns.size());
  }

  @Test
  void changedMainPromptResumesStuckTaskOnceOnSameSession() {
    Loop created = loopWithTask("stuck", "old prompt", "alpha:sess-stuck");
    writeTaskPromptOnMain("new prompt");

    service.chat(created.getId(), "continue stuck work");

    Loop after = store.get(created.getId()).orElseThrow();
    assertEquals("running", task(after, "t1").getStatus());
    assertEquals("alpha:sess-stuck", task(after, "t1").getWorkerId());
    assertEquals(1, alpha.resumes.size());
    assertEquals("sess-stuck", alpha.resumes.getFirst().nativeSessionId());
    assertEquals("new prompt", alpha.resumes.getFirst().prompt());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void changedMainPromptResumesFailedTaskOnce() {
    Loop created = loopWithTask("failed", "old prompt", "alpha:sess-failed");
    writeTaskPromptOnMain("retry with this fix");

    service.chat(created.getId(), "continue failed work");

    assertEquals("running", task(store.get(created.getId()).orElseThrow(), "t1").getStatus());
    assertEquals(1, alpha.resumes.size());
    assertEquals("sess-failed", alpha.resumes.getFirst().nativeSessionId());
    assertEquals("retry with this fix", alpha.resumes.getFirst().prompt());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void unchangedMainPromptNeverRetriesStuckOrFailedTask() {
    for (String status : List.of("stuck", "failed")) {
      Loop created = loopWithTask(status, "same prompt", "alpha:sess-" + status);
      writeTaskPromptOnMain("same prompt");

      service.chat(created.getId(), "leave prompt alone");

      assertEquals(status, task(store.get(created.getId()).orElseThrow(), "t1").getStatus());
    }
    assertEquals(0, alpha.resumes.size());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void changedMainPromptDoesNotResumeRunningOrDoneTask() {
    for (String status : List.of("running", "done")) {
      Loop created = loopWithTask(status, "old prompt", "alpha:sess-" + status);
      writeTaskPromptOnMain("new prompt for " + status);

      service.chat(created.getId(), "edit non-continuable prompt");

      assertEquals(status, task(store.get(created.getId()).orElseThrow(), "t1").getStatus());
    }
    assertEquals(0, alpha.resumes.size());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void invalidMainTasksFileDoesNotDispatchPromptChange() {
    Loop created = loopWithTask("stuck", "old prompt", "alpha:sess-stuck");
    main.onTurn =
        req ->
            store
                .artifacts(req.loopId())
                .write(
                    LoopArtifacts.TASKS,
                    """
                    ## t1 Invalid
                    - stage: f4
                    - assignee:
                    - dependsOn:
                    - prompt:
                      changed but invalid
                    """);

    service.chat(created.getId(), "invalid edit");

    Loop after = store.get(created.getId()).orElseThrow();
    assertEquals("stuck", task(after, "t1").getStatus());
    assertEquals("old prompt", task(after, "t1").getPrompt());
    assertEquals(0, alpha.resumes.size());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void failedTaskWithoutSessionIsNotReplacedAfterPromptChange() {
    Loop created = loopWithTask("failed", "old prompt", "");
    writeTaskPromptOnMain("new prompt");

    service.chat(created.getId(), "continue failed work");

    Task after = task(store.get(created.getId()).orElseThrow(), "t1");
    assertEquals("failed", after.getStatus());
    assertEquals("new prompt", after.getPrompt());
    assertEquals("任务尚未绑定，无法继续", after.getLastEvent());
    assertEquals(0, alpha.resumes.size());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void continueReplaysWhenSessionUnrecoverableWithoutAssistantEvents() {
    Loop created = loopWithTask("stuck", "old prompt", "alpha:sess-lost");
    alpha.unrecoverable = true;

    service.continueTask(created.getId(), "t1", "new prompt");

    assertEquals(1, alpha.spawns.size());
    assertTrue(alpha.spawns.getFirst().prompt().contains("先前 session 不可恢复"));
    assertTrue(alpha.spawns.getFirst().prompt().contains("new prompt"));
  }

  @Test
  void continueDoesNotReplayWhenAssistantEventsExist() {
    Loop created = loopWithTask("stuck", "old prompt", "alpha:sess-lost");
    new com.loopaide.workers.SessionJournal(store)
        .stream(
            created.getId(),
            "t1",
            "old",
            "continue",
            "sess-lost",
            new WorkerTypes.StreamEvent("assistant", "sess-lost", false, false, "partial"));
    alpha.unrecoverable = true;

    assertThrows(
        com.loopaide.workers.UnrecoverableSessionException.class,
        () -> service.continueTask(created.getId(), "t1", "new prompt"));
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void ordinaryResumeFailureDoesNotReplay() {
    Loop created = loopWithTask("stuck", "old prompt", "alpha:sess-1");
    alpha.resumeFailure = new com.loopaide.workers.WorkerException("timeout");

    assertThrows(
        com.loopaide.workers.WorkerException.class,
        () -> service.continueTask(created.getId(), "t1", "new prompt"));
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void namedPlanAssignsWorkspaceToGeneratedTasks() throws Exception {
    Path workspace = tmp.resolve("repo");
    Files.createDirectories(workspace);

    Loop loop =
        service.plan(
            "domain-watch",
            "巡检域名",
            workspace.toString(),
            true,
            "alpha");
    loop =
        service.applyTurn(
            loop.getId(), supervisorTurn(task("t1", "alpha", "one", List.of())));

    assertEquals("domain-watch", loop.getId());
    assertEquals(workspace.toAbsolutePath().normalize().toString(), loop.getWorkspace());
    assertEquals(workspace.toAbsolutePath().normalize().toString(), task(loop, "t1").getCwd());
    assertEquals(workspace.toAbsolutePath().normalize(), main.requests.getFirst().cwd());
  }

  @Test
  void applyKicksIndependentTasksInParallelWithDistinctWorkers() {
    service = new DefaultLoopService(store, subs(), mains(), countingLauncher());

    Loop loop = service.plan("正交两摊", false, "alpha");
    service.applyTurn(
        loop.getId(),
        supervisorTurn(
            task("t1", "alpha", "one", List.of()), task("t2", "beta", "two", List.of())));
    Loop applied = service.apply(loop.getId());

    assertEquals("running", task(applied, "t1").getStatus());
    assertEquals("running", task(applied, "t2").getStatus());
    assertEquals(1, alpha.spawns.size());
    assertEquals(1, beta.spawns.size());
    assertFalse(store.artifacts(loop.getId()).triggerAt().isEmpty());
    assertNotEquals(task(applied, "t1").getWorkerId(), task(applied, "t2").getWorkerId());
    assertFalse(task(applied, "t1").getWorkerId().isBlank());
    assertFalse(task(applied, "t2").getWorkerId().isBlank());
    for (String id : List.of("f4", "f5", "f6", "f7")) {
      assertFalse(LoopStatus.stage(applied, id).isStale(), id);
      assertEquals("pending", LoopStatus.stage(applied, id).getStatus());
    }
  }

  @Test
  void dependsOnWaitsUntilParentsDone() {
    Loop loop = service.plan("有依赖", false, "alpha");
    service.applyTurn(
        loop.getId(),
        supervisorTurn(
            task("t1", "alpha", "first", List.of()),
            task("t2", "beta", "second", List.of("t1"))));
    loop = service.apply(loop.getId());
    assertEquals("running", task(loop, "t1").getStatus());
    assertEquals("pending", task(loop, "t2").getStatus());
    assertEquals(0, beta.spawns.size());

    service.done(loop.getId(), "t1");
    Loop after = store.get(loop.getId()).orElseThrow();
    assertEquals("running", task(after, "t2").getStatus());
    assertEquals(1, beta.spawns.size());
    assertEquals(1, main.turnCount.get());
  }

  @Test
  void maxRunningQueuesExtraReadyTasks() {
    Loop created = store.create("cap", "alpha", "alpha", "/bin/alpha", "beta");
    created.setMaxRunning(1);
    store.put(created);

    service.applyTurn(
        created.getId(),
        supervisorTurn(task("t1", "alpha", "a", List.of()), task("t2", "beta", "b", List.of())));
    service.apply(created.getId());
    Loop loop = store.get(created.getId()).orElseThrow();

    long running = loop.getTasks().stream().filter(t -> "running".equals(t.getStatus())).count();
    long pending = loop.getTasks().stream().filter(t -> "pending".equals(t.getStatus())).count();
    assertEquals(1, running);
    assertEquals(1, pending);
    assertEquals(0, main.turnCount.get());
  }

  @Test
  void bindRejectsMainWorkerId() {
    main.turns.add(turn());
    Loop loop = service.plan("绑主", false, "alpha");
    service.addTask(loop.getId(), "活", "alpha");
    Loop withTask = store.get(loop.getId()).orElseThrow();
    String taskId = withTask.getTasks().getFirst().getId();

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> service.bind(loop.getId(), taskId, loop.getMainWorkerId()));
    assertTrue(ex.getMessage().contains("主 agent"));
    assertTrue(
        store.get(loop.getId()).orElseThrow().getTasks().getFirst().getWorkerId() == null
            || store.get(loop.getId()).orElseThrow().getTasks().getFirst().getWorkerId().isBlank());
  }

  @Test
  void applyTurnParseFailureLeavesTasks() {
    Loop created = service.plan("解析", false, "alpha");
    Loop loop =
        service.applyTurn(
            created.getId(), supervisorTurn(task("t1", "alpha", "keep", List.of())));
    assertEquals(1, loop.getTasks().size());

    SupervisorTurn bad =
        new SupervisorTurn(
            "x",
            List.of(new SupervisorTurn.TaskSpec(null, "no-id", "alpha", "p", List.of())),
            List.of(),
            "",
            "");
    assertThrows(IllegalArgumentException.class, () -> service.applyTurn(loop.getId(), bad));
    Loop after = store.get(loop.getId()).orElseThrow();
    assertEquals(1, after.getTasks().size());
    assertEquals("t1", after.getTasks().getFirst().getId());
  }

  @Test
  void firstPlanBindsMainSessionFromTurnNotLoopId() {
    main.turns.add(turn());
    Loop loop = service.plan("第一摊", false, "alpha");
    assertEquals("", main.workerIdsAtTurn.getFirst());
    assertEquals("alpha:sess-" + loop.getId(), loop.getMainWorkerId());
    assertNotEquals("alpha:" + loop.getId(), loop.getMainWorkerId());
  }

  @Test
  void twoLoopsDoNotShareMainWorkerIdAndLaterPlanResumes() {
    main.turns.add(turn());
    main.turns.add(turn());
    main.turns.add(turn());

    Loop first = service.plan("第一摊", false, "alpha");
    String firstMain = first.getMainWorkerId();
    Loop second = service.plan("第二摊", true, "alpha");
    assertNotEquals(firstMain, second.getMainWorkerId());
    assertFalse(firstMain.isBlank());
    assertFalse(second.getMainWorkerId().isBlank());

    service.use(first.getId());
    Loop resumed = service.plan("继续第一摊", false, null);
    assertEquals(first.getId(), resumed.getId());
    assertEquals(firstMain, resumed.getMainWorkerId());
  }

  @Test
  void watchDoesNotTickWhenAllRunning() {
    Loop created = store.create("run", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("doing");
    t.setStatus("running");
    t.setPrompt("go");
    t.setAssignee("alpha");
    created.getTasks().add(t);
    store.put(created);

    service.watchOnce();
    assertEquals(0, main.turnCount.get());
  }

  @Test
  void watchTicksWhenNeedsJudgment() {
    main.turns.add("tick reply");
    Loop created = store.create("stuck", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("stuck");
    t.setStatus("stuck");
    t.setPrompt("go");
    t.setAssignee("alpha");
    t.setWorkerId("alpha:sess");
    t.setControl("harness");
    created.getTasks().add(t);
    store.put(created);

    service.watchOnce();
    assertEquals(1, main.turnCount.get());
    assertEquals("tick", main.requests.getFirst().mode());
  }

  @Test
  void continueTaskResumesWithoutMain() {
    Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("work");
    t.setStatus("stuck");
    t.setAssignee("alpha");
    t.setWorkerId("alpha:sess-1");
    t.setControl("harness");
    created.getTasks().add(t);
    store.put(created);

    Loop after = service.continueTask(created.getId(), "t1", null);
    assertEquals("running", task(after, "t1").getStatus());
    assertEquals(1, alpha.resumes.size());
    assertEquals("继续完成该任务", alpha.resumes.getFirst().prompt());
    assertEquals(0, main.turnCount.get());
  }

  @Test
  void continueRefusesHumanControl() {
    Loop created = store.create("h", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("work");
    t.setAssignee("alpha");
    t.setWorkerId("alpha:sess-1");
    t.setControl("human");
    created.getTasks().add(t);
    store.put(created);

    IllegalStateException ex =
        assertThrows(IllegalStateException.class, () -> service.continueTask(created.getId(), "t1", "x"));
    assertTrue(ex.getMessage().contains("人工"));
    assertEquals(0, alpha.resumes.size());
  }

  @Test
  void kickBindsWorkerAndMarksDoneFromStream() throws Exception {
    ScriptedSubAgent scripted = new ScriptedSubAgent("alpha");
    SubAgentRegistry subs = new SubAgentRegistry();
    subs.register(scripted);
    subs.register(beta);
    MainAgentRegistry mains = new MainAgentRegistry();
    mains.register(main);
    service =
        new DefaultLoopService(store, subs, mains, new CliTaskLauncher(new StreamReader(store)));

    Loop loop = service.plan("真正拉起", false, "alpha");
    service.applyTurn(
        loop.getId(), supervisorTurn(task("t1", "alpha", "one", List.of())));
    loop = service.apply(loop.getId());
    Task t1 = task(loop, "t1");
    assertEquals("alpha:s1", t1.getWorkerId());
    assertTrue(t1.getPid() != null && t1.getPid() > 0);

    Task done = awaitDone(loop.getId(), "t1");
    assertEquals("done", done.getStatus());
    assertNotEquals(loop.getMainWorkerId(), done.getWorkerId());
  }

  @Test
  void kickUnknownKindIsChinese() {
    Loop created = store.create("k", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("work");
    t.setPrompt("go");
    t.setAssignee("nope");
    t.setStatus("pending");
    created.getTasks().add(t);
    store.put(created);

    RuntimeException ex =
        assertThrows(RuntimeException.class, () -> service.kick(created.getId(), "t1"));
    assertTrue(ex.getMessage().contains("未知"));
  }

  @Test
  void f5NotKickedWhileF4Unfinished() {
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    Task t4 = pending("t4", "f4", "alpha", "act", List.of());
    Task t5 = pending("t5", "f5", "beta", "verify", List.of());
    created.getTasks().addAll(List.of(t4, t5));
    store.put(created);

    service.watchOnce();
    Loop after = store.get(created.getId()).orElseThrow();
    assertEquals("running", task(after, "t4").getStatus());
    assertEquals("pending", task(after, "t5").getStatus());
    assertEquals(1, alpha.spawns.size());
    assertEquals(0, beta.spawns.size());

    writeReady(created.getId());
    service.apply(created.getId());
    after = store.get(created.getId()).orElseThrow();
    assertEquals("running", task(after, "t4").getStatus());
    assertEquals("pending", task(after, "t5").getStatus());
    assertEquals(0, beta.spawns.size());
  }

  @Test
  void sameStageReadyTasksKickedTogether() {
    service = new DefaultLoopService(store, subs(), mains(), countingLauncher());
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    created
        .getTasks()
        .addAll(
            List.of(
                pending("t1", "f4", "alpha", "one", List.of()),
                pending("t2", "f4", "beta", "two", List.of())));
    store.put(created);
    writeReady(created.getId());
    Loop after = service.apply(created.getId());
    assertEquals("running", task(after, "t1").getStatus());
    assertEquals("running", task(after, "t2").getStatus());
    assertNotEquals(task(after, "t1").getWorkerId(), task(after, "t2").getWorkerId());
  }

  @Test
  void userDoneKicksDependentWithoutMain() {
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    created
        .getTasks()
        .addAll(
            List.of(
                pending("t1", "f4", "alpha", "first", List.of()),
                pending("t2", "f4", "beta", "second", List.of("t1"))));
    store.put(created);
    writeReady(created.getId());
    service.apply(created.getId());
    int turns = main.turnCount.get();
    service.done(created.getId(), "t1");
    Loop after = store.get(created.getId()).orElseThrow();
    assertEquals("done", task(after, "t1").getStatus());
    assertEquals("running", task(after, "t2").getStatus());
    assertEquals(1, beta.spawns.size());
    assertEquals(turns, main.turnCount.get());
  }

  @Test
  void streamSuccessMarksHumanDoneAndGoalRewriteStalesWithoutKilling() throws Exception {
    AtomicReference<TaskLauncher.Listener> listener = new AtomicReference<>();
    TaskLauncher cap =
        (agent, spec, loopId, taskId, l) -> {
          listener.set(l);
          return Optional.of(new TaskLauncher.Started(99L, agent.kind() + ":s1"));
        };
    service = new DefaultLoopService(store, subs(), mains(), cap);

    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    created.getTasks().add(pending("t1", "f4", "alpha", "go", List.of()));
    store.put(created);
    writeReady(created.getId());
    service.apply(created.getId());

    Process sleep =
        new ProcessBuilder("sleep", "20")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    try {
      Loop live = store.get(created.getId()).orElseThrow();
      Task t1 = task(live, "t1");
      t1.setControl("human");
      store.put(live);

      listener.get().onEvent(new WorkerTypes.StreamEvent("result", null, true, false, "ok"), "alpha:s1", 99L);
      assertEquals("done", task(store.get(created.getId()).orElseThrow(), "t1").getStatus());

      Loop again = store.get(created.getId()).orElseThrow();
      t1 = task(again, "t1");
      t1.setStatus("running");
      t1.setLastEvent("user");
      t1.setPid(sleep.pid());
      t1.setWorkerId("alpha:s1");
      store.put(again);

      service.writeArtifact(created.getId(), LoopArtifacts.GOAL, "新目标\n");
      Loop after = store.get(created.getId()).orElseThrow();
      assertEquals("pending", LoopStatus.stage(after, "f1").getStatus());
      assertFalse(LoopStatus.stage(after, "f2").isStale());
      for (String id : List.of("f3", "f4", "f5", "f6", "f7")) {
        assertTrue(LoopStatus.stage(after, id).isStale(), id);
      }
      assertEquals("alpha:s1", task(after, "t1").getWorkerId());
      assertEquals(sleep.pid(), task(after, "t1").getPid());
      assertTrue(sleep.isAlive());
    } finally {
      sleep.destroyForcibly();
    }
  }

  @Test
  void taskAgentLogsCorrelatedInputAndOutputWithSession() {
    AtomicReference<TaskLauncher.Listener> listener = new AtomicReference<>();
    TaskLauncher cap =
        (agent, spec, loopId, taskId, l) -> {
          listener.set(l);
          return Optional.of(new TaskLauncher.Started(99L, "alpha:s1"));
        };
    service = new DefaultLoopService(store, subs(), mains(), cap);
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    created.getTasks().add(pending("t1", "f4", "alpha", "implement it", List.of()));
    store.put(created);
    writeReady(created.getId());

    Logger logger = (Logger) LoggerFactory.getLogger(DefaultLoopService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      service.apply(created.getId());
      listener
          .get()
          .onEvent(
              new WorkerTypes.StreamEvent("result", "s1", true, false, "completed"),
              "alpha:s1",
              99L);
      listener.get().onExit(0, true, false, 99L);

      List<String> messages =
          appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
      String input =
          messages.stream().filter(line -> line.contains("\"event\":\"agent.input\"")).findFirst().orElseThrow();
      String output =
          messages.stream().filter(line -> line.contains("\"event\":\"agent.output\"")).findFirst().orElseThrow();
      assertTrue(input.contains("\"loopId\":\"" + created.getId() + "\""));
      assertTrue(input.contains("\"taskId\":\"t1\""));
      assertTrue(input.contains("\"input\":\"implement it\""));
      assertTrue(output.contains("\"sessionId\":\"s1\""));
      assertTrue(output.contains("\"workerId\":\"alpha:s1\""));
      assertTrue(output.contains("\"pid\":99"));
      assertTrue(output.contains("\"output\":\"completed\""));
      String requestId = input.replaceFirst(".*\"requestId\":\"([^\"]+)\".*", "$1");
      assertTrue(output.contains("\"requestId\":\"" + requestId + "\""));
    } finally {
      logger.detachAppender(appender);
    }
  }

  @Test
  void planThenApplyWithoutCriteriaStillKicksReadyParallel() {
    service = new DefaultLoopService(store, subs(), mains(), countingLauncher());
    main.turns.add("plan reply");

    Loop created = service.plan("补登录", false, "alpha");
    service.applyTurn(
        created.getId(),
        new SupervisorTurn(
            "补登录",
            List.of(task("t1", "alpha", "ui", List.of()), task("t2", "beta", "api", List.of())),
            List.of(),
            "notes",
            "",
            List.of(),
            "正交拆"));
    Loop applied = service.apply(created.getId());
    assertTrue(store.artifacts(applied.getId()).triggerAt().isPresent());
    assertEquals("running", task(applied, "t1").getStatus());
    assertEquals("running", task(applied, "t2").getStatus());
    assertNotEquals(task(applied, "t1").getWorkerId(), task(applied, "t2").getWorkerId());
  }

  @Test
  void applyTurnWritesSpecAndTasksAndBadTasksMdIsUnparseable() {
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    service.applyTurn(
        created.getId(),
        new SupervisorTurn(
            "补登录",
            List.of(task("t1", "alpha", "ui", List.of())),
            List.of(),
            "已齐",
            "",
            List.of(new SupervisorTurn.Criterion("C1", "能登录", "")),
            "正交拆"));
    LoopArtifacts arts = store.artifacts(created.getId());
    assertTrue(arts.read(LoopArtifacts.SPEC).orElse("").contains("能登录"));
    assertTrue(arts.read(LoopArtifacts.TASKS).orElse("").contains("## t1"));

    arts.write(
        LoopArtifacts.TASKS, "## t1 手改\n- stage: f4\n- assignee: alpha\n- dependsOn:\n- prompt:\n  ui\n");
    SpecStatus ok = service.specStatus(created.getId());
    assertFalse(ok.gaps().stream().anyMatch(g -> "unparseable_tasks".equals(g.code())));

    arts.write(LoopArtifacts.TASKS, "这不是任务图");
    SpecStatus bad = service.specStatus(created.getId());
    assertTrue(bad.gaps().stream().anyMatch(g -> "unparseable_tasks".equals(g.code())));
    assertFalse(bad.applyReady());
  }

  @Test
  void applyTurnMayWriteVerifyDecisionsExitWithoutTouchingRepo() throws Exception {
    Path repo = tmp.resolve("biz");
    Files.createDirectories(repo.resolve("src"));
    Loop created = store.create("g", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = pending("t1", "f4", "alpha", "ui", List.of());
    t.setCwd(repo.toString());
    created.getTasks().add(t);
    store.put(created);

    service.applyTurn(
        created.getId(),
        new SupervisorTurn(
            "补登录",
            List.of(task("t1", "alpha", "ui", List.of())),
            List.of(),
            "已齐",
            "",
            List.of(new SupervisorTurn.Criterion("C1", "能登录", "")),
            "正交拆",
            "- C1: pass 测过",
            "采用前后端拆",
            "next: f3"));

    LoopArtifacts arts = store.artifacts(created.getId());
    assertTrue(arts.read(LoopArtifacts.SPEC).orElse("").contains("能登录"));
    assertTrue(arts.read(LoopArtifacts.DESIGN).orElse("").contains("正交拆"));
    assertTrue(arts.read(LoopArtifacts.TASKS).orElse("").contains("## t1"));
    assertTrue(arts.read(LoopArtifacts.VERIFY).orElse("").contains("C1: pass"));
    assertTrue(arts.read(LoopArtifacts.DECISIONS).orElse("").contains("前后端拆"));
    assertTrue(arts.read(LoopArtifacts.EXIT).orElse("").contains("next: f3"));
    assertTrue(Files.notExists(repo.resolve("verify.md")));
    assertTrue(Files.notExists(repo.resolve("decisions.md")));
    assertTrue(Files.notExists(repo.resolve("exit.md")));
    assertTrue(Files.notExists(repo.resolve("goal.md")));
  }

  @Test
  void chatInlinesCitedWorkspaceLine() throws Exception {
    Path ws = tmp.resolve("ws");
    Files.createDirectories(ws.resolve("src"));
    Files.writeString(ws.resolve("src/A.java"), "one\ntwo\nLINE_THREE_UNIQUE\nfour\nfive\n");
    String prev = System.getProperty("user.dir");
    System.setProperty("user.dir", ws.toString());
    try {
      main.turns.add(turn());
      main.turns.add(turn());
      Loop loop = service.plan("引用", false, "alpha");
      service.chat(loop.getId(), "看 src/A.java:3");
      assertTrue(main.requests.getLast().userMessage().contains("LINE_THREE_UNIQUE"));
    } finally {
      System.setProperty("user.dir", prev);
    }
  }

  @Test
  void chatReturnsAssistantTextWithoutReplacingLoopGoal() {
    main.turns.add("plan reply");
    main.turns.add("你可以随意聊天，我也可以继续帮你拆任务。");
    Loop loop = service.plan("原目标", false, "alpha");

    String reply = service.chat(loop.getId(), "jo");

    assertEquals("你可以随意聊天，我也可以继续帮你拆任务。", reply);
    assertEquals("原目标", store.get(loop.getId()).orElseThrow().getGoal());
    assertTrue(
        main.requests.getLast().extraSystemPrompt() == null
            || main.requests.getLast().extraSystemPrompt().isBlank());
  }

  @Test
  void continueInlinesCitedTaskCwdLine() throws Exception {
    Path ws = tmp.resolve("repo");
    Files.createDirectories(ws.resolve("src"));
    Files.writeString(ws.resolve("src/A.java"), "one\ntwo\nLINE_THREE_UNIQUE\nfour\nfive\n");
    Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = pending("t1", "f4", "alpha", "go", List.of());
    t.setStatus("stuck");
    t.setWorkerId("alpha:sess-1");
    t.setCwd(ws.toString());
    created.getTasks().add(t);
    store.put(created);

    service.continueTask(created.getId(), "t1", "看 src/A.java:3");
    assertEquals(1, alpha.resumes.size());
    assertTrue(alpha.resumes.getFirst().prompt().contains("LINE_THREE_UNIQUE"));
  }

  @Test
  void continueRejectsPathOutsideWorkspace() {
    Path ws = tmp.resolve("repo");
    Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = pending("t1", "f4", "alpha", "go", List.of());
    t.setStatus("stuck");
    t.setWorkerId("alpha:sess-1");
    t.setCwd(ws.toString());
    created.getTasks().add(t);
    store.put(created);

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> service.continueTask(created.getId(), "t1", "../../etc/passwd:1"));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertEquals(0, alpha.resumes.size());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void continueRejectsLinePastEof() throws Exception {
    Path ws = tmp.resolve("repo");
    Files.createDirectories(ws.resolve("src"));
    Files.writeString(ws.resolve("src/A.java"), "one\ntwo\n");
    Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = pending("t1", "f4", "alpha", "go", List.of());
    t.setStatus("stuck");
    t.setWorkerId("alpha:sess-1");
    t.setCwd(ws.toString());
    created.getTasks().add(t);
    store.put(created);

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> service.continueTask(created.getId(), "t1", "src/A.java:9"));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertEquals(0, alpha.resumes.size());
  }

  @Test
  void continueWhilePidLiveQueuesAndDoesNotKill() throws Exception {
    Process sleep =
        new ProcessBuilder("sleep", "25")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    try {
      Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
      Task t = pending("t1", "f4", "alpha", "go", List.of());
      t.setStatus("running");
      t.setWorkerId("alpha:sess-1");
      t.setPid(sleep.pid());
      created.getTasks().add(t);
      store.put(created);

      Loop after = service.continueTask(created.getId(), "t1", "第二句");
      assertTrue(sleep.isAlive());
      assertEquals(1, task(after, "t1").getQueue().size());
      assertEquals("第二句", task(after, "t1").getQueue().getFirst());
      assertEquals(0, alpha.resumes.size());
      assertEquals(sleep.pid(), task(after, "t1").getPid());
    } finally {
      sleep.destroyForcibly();
    }
  }

  @Test
  void stopSignalsKeepsWorkerId() throws Exception {
    Process sleep =
        new ProcessBuilder("sleep", "25")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    try {
      Loop created = store.create("s", "alpha", "alpha", "/bin/alpha", "beta");
      Task t = pending("t1", "f4", "alpha", "go", List.of());
      t.setStatus("running");
      t.setWorkerId("alpha:sess-keep");
      t.setPid(sleep.pid());
      created.getTasks().add(t);
      store.put(created);

      Loop after = service.stop(created.getId(), "t1");
      assertEquals("alpha:sess-keep", task(after, "t1").getWorkerId());
      assertTrue(sleep.waitFor(3, TimeUnit.SECONDS));
      assertFalse(sleep.isAlive());
    } finally {
      sleep.destroyForcibly();
    }
  }

  @Test
  void stopMainSignalsKeepsWorkerId() throws Exception {
    Process sleep =
        new ProcessBuilder("sleep", "25")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    Loop created = store.create("s", "alpha", "alpha", "/bin/alpha", "beta");
    try {
      created.setMainWorkerId("alpha:sess-main");
      store.put(created);
      LiveMainTurns.attach(created.getId(), sleep.pid());

      Loop after = service.stopMain(created.getId());
      assertEquals("alpha:sess-main", after.getMainWorkerId());
      assertEquals("harness", after.getMainControl());
      assertTrue(sleep.waitFor(3, TimeUnit.SECONDS));
      assertFalse(sleep.isAlive());
    } finally {
      LiveMainTurns.detach(created.getId(), sleep.pid());
      sleep.destroyForcibly();
    }
  }

  @Test
  void f7AdvanceNextIncrementsRoundWithoutDone() {
    Loop created = store.create("r", "alpha", "alpha", "/bin/alpha", "beta");
    for (String id : List.of("f1", "f2", "f3", "f4", "f5", "f6")) {
      LoopStatus.stage(created, id).setStatus("done");
    }
    store.put(created);
    store.artifacts(created.getId()).write(LoopArtifacts.EXIT, "next: f3\n");
    Loop after = service.stageAdvance(created.getId(), "f7");
    assertEquals(2, after.getRound());
    assertEquals("f3", LoopStatus.currentStage(after));
    assertEquals("running", after.getStatus());
    assertEquals("pending", LoopStatus.stage(after, "f3").getStatus());
    assertEquals("done", LoopStatus.stage(after, "f2").getStatus());
  }

  @Test
  void f7AdvanceWithoutNextMarksLoopDone() {
    Loop created = store.create("d", "alpha", "alpha", "/bin/alpha", "beta");
    for (String id : List.of("f1", "f2", "f3", "f4", "f5", "f6")) {
      LoopStatus.stage(created, id).setStatus("done");
    }
    Task extra = pending("t9", "f4", "alpha", "later", List.of());
    created.getTasks().add(extra);
    store.put(created);
    store.artifacts(created.getId()).write(LoopArtifacts.EXIT, "本轮结束\n");
    Loop after = service.stageAdvance(created.getId(), "f7");
    assertEquals("done", after.getStatus());
    assertEquals("pending", task(after, "t9").getStatus());
    assertEquals(0, alpha.spawns.size());
  }

  @Test
  void orchestratorSourcesDoNotNameConcreteClis() throws Exception {
    Path root = Path.of("src");
    try (Stream<Path> walk = Files.walk(root.resolve("main/java/com/loopaide/orchestrator"));
        Stream<Path> tests = Files.walk(root.resolve("test/java/com/loopaide/orchestrator"))) {
      Stream.concat(walk, tests)
          .filter(p -> p.toString().endsWith(".java"))
          .forEach(
              p -> {
                try {
                  String src = Files.readString(p).toLowerCase();
                  String one = "cur" + "sor";
                  String two = "cod" + "ex";
                  assertFalse(src.contains(one), () -> p + " contains forbidden kind");
                  assertFalse(src.contains(two), () -> p + " contains forbidden kind");
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
              });
    }
  }

  @Test
  void pendingSiblingStillKicksWhenPeerFailed() {
    service = new DefaultLoopService(store, subs(), mains(), countingLauncher());
    Loop created = store.create("fanout", "alpha", "alpha", "/bin/alpha", "beta");
    created.setMainWorkerId("alpha:main");
    Task failed = pending("t1", "f4", "alpha", "one", List.of());
    failed.setStatus("failed");
    Task ready = pending("t2", "f4", "beta", "two", List.of());
    created.getTasks().addAll(List.of(failed, ready));
    store.put(created);
    writeReady(created.getId());

    Loop after = service.apply(created.getId());

    assertEquals("blocked", after.getStatus());
    assertEquals("failed", task(after, "t1").getStatus());
    assertEquals("running", task(after, "t2").getStatus());
    assertEquals(1, beta.spawns.size());
    assertEquals(0, alpha.spawns.size());
    assertEquals(0, main.turnCount.get());
    assertFalse(task(after, "t2").getWorkerId() == null || task(after, "t2").getWorkerId().isBlank());
    assertNotEquals(created.getMainWorkerId(), task(after, "t2").getWorkerId());
  }

  @Test
  void continueTaskResumesFailedWithoutMain() {
    Loop created = store.create("c", "alpha", "alpha", "/bin/alpha", "beta");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("work");
    t.setStatus("failed");
    t.setAssignee("alpha");
    t.setWorkerId("alpha:sess-failed");
    t.setControl("harness");
    created.getTasks().add(t);
    store.put(created);

    Loop after = service.continueTask(created.getId(), "t1", "继续");

    assertEquals("running", task(after, "t1").getStatus());
    assertEquals("alpha:sess-failed", task(after, "t1").getWorkerId());
    assertEquals(1, alpha.resumes.size());
    assertEquals("sess-failed", alpha.resumes.getFirst().nativeSessionId());
    assertEquals("继续", alpha.resumes.getFirst().prompt());
    assertEquals(0, main.turnCount.get());
    assertEquals(0, alpha.spawns.size());
  }

  private static String turn(SupervisorTurn.TaskSpec... tasks) {
    return "main reply";
  }

  private static SupervisorTurn supervisorTurn(SupervisorTurn.TaskSpec... tasks) {
    return new SupervisorTurn(
        "g",
        List.of(tasks),
        List.of(),
        "已齐",
        "",
        List.of(new SupervisorTurn.Criterion("C1", "能通过", "")),
        "正交拆");
  }

  private static SupervisorTurn.TaskSpec task(
      String id, String assignee, String prompt, List<String> dependsOn) {
    return new SupervisorTurn.TaskSpec(id, id, assignee, prompt, dependsOn);
  }

  private static Task pending(String id, String stage, String assignee, String prompt, List<String> deps) {
    Task t = new Task();
    t.setId(id);
    t.setTitle(id);
    t.setStage(stage);
    t.setAssignee(assignee);
    t.setPrompt(prompt);
    t.setDependsOn(deps);
    t.setStatus("pending");
    t.setControl("harness");
    return t;
  }

  private Loop loopWithTask(String status, String prompt, String workerId) {
    Loop loop =
        store.create(
            "dispatch-" + status + "-" + store.listLoops().size(),
            "Dispatch " + status,
            tmp.toString(),
            "alpha",
            "alpha",
            "/bin/alpha",
            "beta");
    Task task = pending("t1", "f4", "alpha", prompt, List.of());
    task.setStatus(status);
    task.setWorkerId(workerId);
    loop.getTasks().add(task);
    store.put(loop);
    writeReady(loop.getId());
    return loop;
  }

  private void writeTaskPromptOnMain(String prompt) {
    main.onTurn =
        req ->
            store
                .artifacts(req.loopId())
                .write(LoopArtifacts.TASKS, taskMarkdown("t1", "t1", "alpha", prompt));
  }

  private static String taskMarkdown(String id, String title, String assignee, String prompt) {
    return """
        ## %s %s
        - stage: f4
        - assignee: %s
        - dependsOn:
        - prompt:
          %s
        """
        .formatted(id, title, assignee, prompt);
  }

  private void writeReady(String loopId) {
    LoopArtifacts arts = store.artifacts(loopId);
    arts.write(LoopArtifacts.SPEC, "- C1: 能通过\n");
    arts.write(LoopArtifacts.DESIGN, "正交拆\n");
    Loop loop = store.get(loopId).orElseThrow();
    if (!loop.getTasks().isEmpty()) {
      arts.write(LoopArtifacts.TASKS, LoopArtifacts.formatTasks(loop.getTasks()));
    }
  }

  private SubAgentRegistry subs() {
    SubAgentRegistry s = new SubAgentRegistry();
    s.register(alpha);
    s.register(beta);
    return s;
  }

  private MainAgentRegistry mains() {
    MainAgentRegistry m = new MainAgentRegistry();
    m.register(main);
    return m;
  }

  private static TaskLauncher countingLauncher() {
    AtomicLong n = new AtomicLong();
    return (agent, spec, loopId, taskId, listener) ->
        Optional.of(new TaskLauncher.Started(n.incrementAndGet(), agent.kind() + ":w" + n.get()));
  }

  private static Task task(Loop loop, String id) {
    return LoopStatus.byId(loop).get(id);
  }

  private Task awaitDone(String loopId, String taskId) throws InterruptedException {
    for (int i = 0; i < 80; i++) {
      Task t = task(store.get(loopId).orElseThrow(), taskId);
      if ("done".equals(t.getStatus())) {
        return t;
      }
      if ("failed".equals(t.getStatus())) {
        throw new AssertionError("任务失败：" + t.getLastEvent());
      }
      TimeUnit.MILLISECONDS.sleep(50);
    }
    Task last = task(store.get(loopId).orElseThrow(), taskId);
    throw new AssertionError("任务未完成：" + last.getStatus() + " " + last.getLastEvent());
  }

  private static final class ScriptedSubAgent extends FakeSubAgent {
    ScriptedSubAgent(String kind) {
      super(kind);
    }

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      super.spawn(req);
      String script = "printf '%s\\n' '{\"type\":\"init\",\"id\":\"s1\"}' '{\"type\":\"done\"}'";
      return new WorkerTypes.SpawnSpec(List.of("sh", "-c", script), req.cwd());
    }

    @Override
    public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
      if (line == null || line.isBlank()) {
        return Optional.empty();
      }
      if (line.contains("\"type\":\"init\"")) {
        return Optional.of(new WorkerTypes.StreamEvent("init", "s1", false, false, null));
      }
      if (line.contains("\"type\":\"done\"")) {
        return Optional.of(new WorkerTypes.StreamEvent("done", null, true, false, null));
      }
      return Optional.empty();
    }
  }

  private static class FakeSubAgent implements SubAgent {
    private final String kind;
    final List<WorkerTypes.SpawnRequest> spawns = new CopyOnWriteArrayList<>();
    final List<WorkerTypes.ResumeRequest> resumes = new CopyOnWriteArrayList<>();
    boolean unrecoverable;
    RuntimeException resumeFailure;

    FakeSubAgent(String kind) {
      this.kind = kind;
    }

    @Override
    public String kind() {
      return kind;
    }

    @Override
    public Optional<WorkerTypes.Discovered> discover() {
      return Optional.of(new WorkerTypes.Discovered(kind, Path.of("/bin").resolve(kind)));
    }

    @Override
    public boolean selectableAsMain() {
      return true;
    }

    @Override
    public boolean selectableAsSub() {
      return true;
    }

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      spawns.add(req);
      return new WorkerTypes.SpawnSpec(List.of(kind, "spawn"), req.cwd());
    }

    @Override
    public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
      resumes.add(req);
      if (unrecoverable) {
        throw new com.loopaide.workers.UnrecoverableSessionException("session gone");
      }
      if (resumeFailure != null) {
        throw resumeFailure;
      }
      return new WorkerTypes.SpawnSpec(List.of(kind, "resume"), req.cwd());
    }

    @Override
    public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req) {
      return new WorkerTypes.PtySpec(List.of(kind), req.cwd());
    }

    @Override
    public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
      return Optional.empty();
    }

    @Override
    public String formatWorkerId(String nativeSessionId) {
      return kind + ":" + nativeSessionId;
    }

    @Override
    public Optional<String> parseNativeId(String workerId) {
      String prefix = kind + ":";
      if (workerId != null && workerId.startsWith(prefix)) {
        return Optional.of(workerId.substring(prefix.length()));
      }
      return Optional.empty();
    }
  }

  private static final class FakeMainAgent implements MainAgent {
    private final String kind;
    private final Store store;
    final List<String> turns = new ArrayList<>();
    final List<TurnRequest> requests = new CopyOnWriteArrayList<>();
    final List<String> workerIdsAtTurn = new CopyOnWriteArrayList<>();
    final AtomicInteger turnCount = new AtomicInteger();
    Consumer<TurnRequest> onTurn = req -> {};

    FakeMainAgent(String kind, Store store) {
      this.kind = kind;
      this.store = store;
    }

    @Override
    public String kind() {
      return kind;
    }

    @Override
    public Optional<WorkerTypes.Discovered> discover() {
      return Optional.of(new WorkerTypes.Discovered(kind, Path.of("/bin").resolve(kind)));
    }

    @Override
    public boolean supportsPty() {
      return true;
    }

    @Override
    public String turn(TurnRequest req) {
      requests.add(req);
      onTurn.accept(req);
      String existing =
          store
              .get(req.loopId())
              .map(Loop::getMainWorkerId)
              .filter(id -> id != null && !id.isBlank())
              .orElse("");
      workerIdsAtTurn.add(existing);
      if (existing.isBlank()) {
        store
            .get(req.loopId())
            .ifPresent(
                loop -> {
                  loop.setMainWorkerId(kind + ":sess-" + loop.getId());
                  store.put(loop);
                });
      }
      int i = turnCount.getAndIncrement();
      if (i < turns.size()) {
        return turns.get(i);
      }
      return "";
    }
  }
}
