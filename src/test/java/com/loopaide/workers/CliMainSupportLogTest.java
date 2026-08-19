package com.loopaide.workers;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.loopaide.store.FileStore;
import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliMainSupportLogTest {
  @TempDir Path tmp;

  @Test
  void systemPromptNamesAllSevenLoopMarkdownArtifacts() {
    String prompt = CliMainSupport.systemPrompt();

    assertTrue(prompt.contains("可以写 loop Markdown 产物"));
    assertFalse(prompt.contains("可以写工作区文件"));
    assertTrue(prompt.contains("loopspec/loops/<loop-id>/"));
    for (String artifact :
        List.of(
            "goal.md",
            "spec.md",
            "design.md",
            "tasks.md",
            "verify.md",
            "decisions.md",
            "exit.md")) {
      assertTrue(prompt.contains("`" + artifact + "`"), artifact);
    }
  }

  @Test
  void systemPromptReservesRuntimeStateForDaemon() {
    String prompt = CliMainSupport.systemPrompt();

    assertTrue(prompt.contains("daemon 独占运行时状态"));
    assertTrue(prompt.contains("不得写 `state.json`、`trigger.json`、PID、session ID、worker ID 或任务运行状态"));
    assertTrue(prompt.contains("不得自行 Apply、kick、启动或绑定任务"));
  }

  @Test
  void systemPromptDefinesExactTaskMarkdownShape() {
    String prompt = CliMainSupport.systemPrompt();

    assertTrue(prompt.contains("## <id> <title>"));
    assertTrue(prompt.contains("- stage:"));
    assertTrue(prompt.contains("- assignee:"));
    assertTrue(prompt.contains("- dependsOn:"));
    assertTrue(prompt.contains("- prompt:\n  <缩进的 prompt 正文>"));
  }

  @Test
  void systemPromptDefinesDelegationAndDaemonContinuationRules() {
    String prompt = CliMainSupport.systemPrompt();

    assertTrue(prompt.contains("禁止自己写业务代码"));
    assertTrue(prompt.contains("交给 subagent"));
    assertTrue(prompt.contains("超出当前 loop 范围"));
    assertTrue(prompt.contains("不得只口头提议"));
    assertTrue(prompt.contains("pending 的任务由 daemon 自动启动"));
    assertTrue(prompt.contains("stuck / failed"));
    assertTrue(prompt.contains("修改对应任务的 `prompt`"));
    assertTrue(prompt.contains("沿用原 session 继续"));
  }

  @Test
  void specSessionPlanPromptUsesPlainTextProtocolAndKeepsExtraSystemPrompt() {
    TurnRequest request =
        new TurnRequest("loop-1", "goal", "plan", "clarify", "{}", "SPEC SESSION EXTRA", tmp);

    String prompt = CliMainSupport.systemPrompt(request);

    assertTrue(prompt.contains("SPEC SESSION EXTRA"));
    assertTrue(prompt.contains("最终回复"));
    assertTrue(prompt.contains("普通文本"));
    assertTrue(prompt.contains("直接维护当前 loop"));
    assertFalse(prompt.contains("输出必须是一段可 JSON.parse"));
    assertFalse(prompt.contains("JSON contract"));
  }

  @Test
  void plainTextIsReturnedVerbatimInEveryMainMode() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");

    for (String mode : List.of("chat", "plan", "tick")) {
      String reply =
          CliMainSupport.turn(
              new TurnRequest(loop.getId(), "goal", mode, "jo", "{}"),
              new PlainTextAgent(),
              new StreamReader(store),
              store);

      assertEquals("Did you mean jo?", reply, mode);
    }
  }

  @Test
  void emptySuccessfulResultReturnsEmptyText() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");

    String reply =
        CliMainSupport.turn(
            new TurnRequest(loop.getId(), "goal", "chat", "jo", "{}"),
            new EmptyTextAgent(),
            new StreamReader(store),
            store);

    assertEquals("", reply);
  }

  @Test
  void logsCorrelatedMainInputAndOutputWithSession() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    Logger logger = (Logger) LoggerFactory.getLogger(CliMainSupport.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      String reply =
          CliMainSupport.turn(
              new TurnRequest(loop.getId(), "goal", "plan", "first message", "{}"),
              new ScriptAgent(),
              new StreamReader(store),
              store);

      assertEquals("agent reply", reply);
      List<String> messages =
          appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
      String input = messages.stream().filter(line -> line.contains("\"event\":\"agent.input\"")).findFirst().orElseThrow();
      String output =
          messages.stream().filter(line -> line.contains("\"event\":\"agent.output\"")).findFirst().orElseThrow();
      assertTrue(input.contains("\"loopId\":\"" + loop.getId() + "\""));
      assertTrue(input.contains("\"taskId\":\"main\""));
      assertTrue(input.contains("\"input\":"));
      assertTrue(output.contains("\"sessionId\":\"main-1\""));
      assertTrue(output.contains("\"workerId\":\"script:main-1\""));
      assertTrue(output.contains("\"status\":\"success\""));
      assertTrue(output.contains("\"output\":"));
      String requestId = input.replaceFirst(".*\"requestId\":\"([^\"]+)\".*", "$1");
      assertTrue(output.contains("\"requestId\":\"" + requestId + "\""));
      List<String> archived = store.readLog(loop.getId(), "agent-io");
      assertTrue(
          archived.stream().anyMatch(line -> line.contains("\"event\":\"agent.input\"")),
          "agent-io log should contain agent.input");
      assertTrue(
          archived.stream().anyMatch(line -> line.contains("\"event\":\"agent.output\"")),
          "agent-io log should contain agent.output");
      assertTrue(
          archived.stream().anyMatch(line -> line.contains("first message")),
          "agent.input JSON should include the prompt");
    } finally {
      logger.detachAppender(appender);
    }
  }

  @Test
  void spawnsMainAgentInRequestedWorkspace() throws Exception {
    Path workspace = tmp.resolve("repo");
    Files.createDirectories(workspace);
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "plan", "first message", "{}", "", workspace),
        agent,
        new StreamReader(store),
        store);

    assertEquals(workspace.toAbsolutePath().normalize(), agent.lastCwd.toAbsolutePath().normalize());
    assertEquals("spawn", agent.lastMode);
    assertFalse(agent.lastPrompt.contains("你是 Loop Aide 的主 agent"));
    assertFalse(agent.lastPrompt.contains("loopspec/loops"));
  }

  @Test
  void planAndTickDoNotPrefixLoopPrompt() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    for (String mode : List.of("plan", "tick")) {
      CliMainSupport.turn(
          new TurnRequest(loop.getId(), "goal", mode, "first message", "{}"),
          agent,
          new StreamReader(store),
          store);
      assertFalse(agent.lastPrompt.contains("你是 Loop Aide 的主 agent"), mode);
      assertFalse(agent.lastPrompt.contains("loop-spec skill"), mode);
      assertFalse(agent.lastPrompt.contains("loopspec/loops"), mode);
    }
  }

  @Test
  void chatDoesNotPrefixLoopPrompt() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "随便聊聊", "{}"),
        agent,
        new StreamReader(store),
        store);

    assertEquals("spawn", agent.lastMode);
    assertTrue(agent.lastPrompt.contains("mode=chat"));
    assertTrue(agent.lastPrompt.contains("随便聊聊"));
    assertFalse(agent.lastPrompt.contains("你是 Loop Aide 的主 agent"));
    assertFalse(agent.lastPrompt.contains("loop-spec skill"));
  }

  @Test
  void turnStopsWhenLiveMainTurnIsSignalled() throws Exception {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    Thread stopper =
        new Thread(
            () -> {
              for (int i = 0; i < 80; i++) {
                if (LiveMainTurns.signal(loop.getId())) {
                  return;
                }
                try {
                  Thread.sleep(50);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  return;
                }
              }
            });
    stopper.start();
    WorkerException err =
        assertThrows(
            WorkerException.class,
            () ->
                CliMainSupport.turn(
                    new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}"),
                    new SleepAgent(),
                    new StreamReader(store),
                    store));
    assertEquals("已中断", err.getMessage());
    stopper.join(3_000);
  }

  @Test
  void askCliModeReachesSpawnRequest() throws Exception {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}", "", null, "ask", "composer-2"),
        agent,
        new StreamReader(store),
        store);

    assertEquals("ask", agent.lastCliMode);
    assertEquals("composer-2", agent.lastModel);
  }

  @Test
  void resumesMainAgentInRequestedWorkspace() throws Exception {
    Path workspace = tmp.resolve("repo");
    Files.createDirectories(workspace);
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    loop.setMainWorkerId("script:main-1");
    loop.setMainCliMode("agent");
    loop.setMainPromptKind("coding");
    store.put(loop);
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}", "", workspace),
        agent,
        new StreamReader(store),
        store);

    assertEquals(workspace.toAbsolutePath().normalize(), agent.lastCwd.toAbsolutePath().normalize());
    assertEquals("resume", agent.lastMode);
  }

  @Test
  void switchingFromAskToAgentSpawnsFreshSessionInsteadOfResume() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "这是什么", "{}", "", null, "ask", null),
        agent,
        new StreamReader(store),
        store);
    assertEquals("spawn", agent.lastMode);
    assertEquals("ask", store.get(loop.getId()).orElseThrow().getMainCliMode());

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "改代码", "{}", "", null, null, null),
        agent,
        new StreamReader(store),
        store);

    assertEquals("spawn", agent.lastMode);
    assertEquals("agent", store.get(loop.getId()).orElseThrow().getMainCliMode());
  }

  @Test
  void sameAgentModeResumesExistingSession() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "先改", "{}"),
        agent,
        new StreamReader(store),
        store);
    assertEquals("spawn", agent.lastMode);

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "再改", "{}"),
        agent,
        new StreamReader(store),
        store);

    assertEquals("resume", agent.lastMode);
    assertEquals("agent", store.get(loop.getId()).orElseThrow().getMainCliMode());
  }

  @Test
  void untrackedSessionSpawnsWhenLeavingAskForAgent() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    loop.setMainWorkerId("script:main-1");
    store.put(loop);
    RecordingAgent agent = new RecordingAgent();

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "改代码", "{}"),
        agent,
        new StreamReader(store),
        store);

    assertEquals("spawn", agent.lastMode);
  }

  @Test
  void journalsMainInputAndAssistantEvents() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}"),
        new ScriptAgent(),
        new StreamReader(store),
        store);

    SessionJournal journal = new SessionJournal(store);
    assertTrue(
        store.readEvents(loop.getId(), SessionJournal.MAIN).stream()
            .anyMatch(line -> line.contains("\"event\":\"input\"")));
    assertTrue(journal.hasAssistantOrTool(loop.getId(), SessionJournal.MAIN));
  }

  @Test
  void replaysWhenNativeSessionIsUnrecoverableAndJournalHasNoAssistant() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    loop.setMainWorkerId("script:gone");
    loop.setMainCliMode("agent");
    loop.setMainPromptKind("coding");
    store.put(loop);
    RecoveringAgent agent = new RecoveringAgent();

    String reply =
        CliMainSupport.turn(
            new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}"),
            agent,
            new StreamReader(store),
            store);

    assertEquals("spawn", agent.lastMode);
    assertTrue(agent.lastPrompt.contains("先前 session 不可恢复"));
    assertTrue(agent.lastPrompt.contains("mode=chat"));
    assertEquals("agent reply", reply);
  }

  @Test
  void doesNotReplayUnrecoverableSessionAfterAssistantEvents() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    loop.setMainWorkerId("script:gone");
    loop.setMainCliMode("agent");
    loop.setMainPromptKind("coding");
    store.put(loop);
    SessionJournal journal = new SessionJournal(store);
    journal.stream(
        loop.getId(),
        SessionJournal.MAIN,
        "old",
        "chat",
        "gone",
        new WorkerTypes.StreamEvent("assistant", "gone", false, false, "already spoke"));
    RecoveringAgent agent = new RecoveringAgent();

    assertThrows(
        UnrecoverableSessionException.class,
        () ->
            CliMainSupport.turn(
                new TurnRequest(loop.getId(), "goal", "chat", "hi", "{}"),
                agent,
                new StreamReader(store),
                store));
    assertEquals(0, agent.spawns.size());
  }

  @Test
  void cursorLikeWritableArgumentsReachSpawnedProcessUnchanged() throws Exception {
    Path argvFile = tmp.resolve("argv.txt");
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");

    CliMainSupport.turn(
        new TurnRequest(loop.getId(), "goal", "plan", "first message", "{}"),
        new WritableArgvAgent(argvFile),
        new StreamReader(store),
        store);

    List<String> argv = Files.readAllLines(argvFile);
    assertTrue(argv.contains("--force"));
    assertTrue(argv.contains("--approve-mcps"));
    assertFalse(argv.contains("--mode"));
    assertFalse(argv.contains("ask"));
  }

  private static final class RecoveringAgent extends ScriptAgent {
    Path lastCwd;
    String lastMode;
    String lastPrompt;
    final List<WorkerTypes.SpawnRequest> spawns = new ArrayList<>();

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      spawns.add(req);
      lastCwd = req.cwd();
      lastMode = "spawn";
      lastPrompt = req.prompt();
      return super.spawn(req);
    }

    @Override
    public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
      throw new UnrecoverableSessionException("session gone");
    }
  }

  private static final class RecordingAgent extends ScriptAgent {
    Path lastCwd;
    String lastMode;
    String lastCliMode;
    String lastModel;
    String lastPrompt;

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      lastCwd = req.cwd();
      lastMode = "spawn";
      lastCliMode = req.cliMode();
      lastModel = req.model();
      lastPrompt = req.prompt();
      return super.spawn(req);
    }

    @Override
    public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
      WorkerTypes.SpawnSpec spec = super.resume(req);
      lastCwd = req.cwd();
      lastMode = "resume";
      return spec;
    }
  }

  private static final class SleepAgent extends ScriptAgent {
    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      return new WorkerTypes.SpawnSpec(List.of("sleep", "25"), req.cwd());
    }
  }

  private static class ScriptAgent implements SubAgent {
    private final CursorSubAgent parser = new CursorSubAgent("/none");

    @Override
    public String kind() {
      return "script";
    }

    @Override
    public Optional<WorkerTypes.Discovered> discover() {
      return Optional.empty();
    }

    @Override
    public boolean selectableAsMain() {
      return true;
    }

    @Override
    public boolean selectableAsSub() {
      return false;
    }

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      List<String> lines =
          List.of(
              "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"main-1\"}",
              "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"session_id\":\"main-1\",\"result\":"
                  + jsonString(result())
                  + "}");
      String script =
          "printf '%s\\n' " + shellQuote(lines.get(0)) + " " + shellQuote(lines.get(1));
      return new WorkerTypes.SpawnSpec(List.of("sh", "-c", script), req.cwd());
    }

    protected String result() {
      return "agent reply";
    }

    @Override
    public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
      return spawn(new WorkerTypes.SpawnRequest(req.prompt(), req.cwd()));
    }

    @Override
    public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
      return parser.parseLine(line);
    }

    @Override
    public String formatWorkerId(String nativeSessionId) {
      return "script:" + nativeSessionId;
    }

    @Override
    public Optional<String> parseNativeId(String workerId) {
      return workerId != null && workerId.startsWith("script:")
          ? Optional.of(workerId.substring("script:".length()))
          : Optional.empty();
    }

    private static String jsonString(String text) {
      return "\""
          + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
          + "\"";
    }

    private static String shellQuote(String text) {
      return "'" + text.replace("'", "'\"'\"'") + "'";
    }
  }

  private static final class PlainTextAgent extends ScriptAgent {
    @Override
    protected String result() {
      return "Did you mean jo?";
    }
  }

  private static final class EmptyTextAgent extends ScriptAgent {
    @Override
    protected String result() {
      return "";
    }
  }

  private static final class WritableArgvAgent extends ScriptAgent {
    private final Path argvFile;

    WritableArgvAgent(Path argvFile) {
      this.argvFile = argvFile;
    }

    @Override
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
      WorkerTypes.SpawnSpec base = super.spawn(req);
      String script =
          "printf '%s\\n' \"$@\" > "
              + shellQuote(argvFile.toString())
              + "; "
              + base.argv().get(2);
      List<String> argv = new ArrayList<>();
      argv.add("sh");
      argv.add("-c");
      argv.add(script);
      argv.add("fixture");
      argv.add("-p");
      argv.add("--force");
      argv.add("--approve-mcps");
      argv.add("--");
      argv.add("prompt");
      return new WorkerTypes.SpawnSpec(List.copyOf(argv), req.cwd());
    }

    private static String shellQuote(String text) {
      return "'" + text.replace("'", "'\"'\"'") + "'";
    }
  }
}
