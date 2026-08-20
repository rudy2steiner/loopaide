package com.loopaide.session;

import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.PersistentSession;
import com.loopaide.workers.QoderCliSubAgent;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import com.loopaide.workers.CursorSubAgent;
import com.loopaide.workers.CodexSubAgent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionChatRunnerTest {
  @TempDir Path tmp;

  private SessionStore store;
  private SubAgent cursor;
  private SessionChatRunner runner;
  private final List<WorkerTypes.SpawnRequest> spawns = new CopyOnWriteArrayList<>();
  private final List<WorkerTypes.ResumeRequest> resumes = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setup() {
    store = new SessionStore(tmp);
    cursor = mockCursor();
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(cursor);
    runner = new SessionChatRunner(store, registry);
  }

  @Test
  void userLineIsOnPendingFileBeforeSpawnReturns() {
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              Path pending;
              try (var stream = Files.list(tmp.resolve("sessions"))) {
                pending =
                    stream
                        .filter(
                            p ->
                                p.getFileName().toString().startsWith("_pending-")
                                    && p.getFileName().toString().endsWith(".jsonl"))
                        .findFirst()
                        .orElseThrow();
              }
              String body = Files.readString(pending, StandardCharsets.UTF_8);
              assertTrue(body.contains("先不要动手改代码"), "user line must hit pending jsonl before CLI");
              assertTrue(body.contains("\"role\":\"user\""));
              return catSpec(initAndResult("native-1", "好"));
            });

    SessionChatRunner.TurnResult result =
        runner.chat("先不要动手改代码", null, "cursor", tmp.toString(), null, null);

    assertEquals("cursor:native-1", result.workerId());
    assertEquals(1, spawns.size());
    SessionSnapshot snap = store.get("cursor:native-1");
    assertEquals("先不要动手改代码", snap.events().getFirst().get("text"));
    assertEquals("user", snap.events().getFirst().get("role"));
  }

  @Test
  void displayListenersSeeUserLineForLiveLogsStream() throws Exception {
    when(cursor.spawn(any())).thenReturn(catSpec(initAndResult("native-live-user", "好")));
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    runner.chat("实现 truncate_number", null, "cursor", tmp.toString(), null, null);

    ChatDisplayEvent user =
        seen.stream().filter(event -> "user".equals(event.type())).findFirst().orElseThrow();
    assertEquals("实现 truncate_number", user.text());
    assertNotNull(user.toCard().get("id"));
    assertEquals(
        user.toCard().get("id"),
        store.get("cursor:native-live-user").events().getFirst().get("id"));

    ChatDisplayEvent assistant =
        seen.stream().filter(event -> "assistant".equals(event.type())).findFirst().orElseThrow();
    assertEquals("好", assistant.text());
    assertNotNull(assistant.toCard().get("id"));
    assertEquals(
        assistant.toCard().get("id"),
        store.get("cursor:native-live-user").events().getLast().get("id"));
  }

  @Test
  void streamedAssistantDeltasShareOneIdAndRetryDoesNotRewrite() throws Exception {
    when(cursor.spawn(any()))
        .thenReturn(
            catSpec(
                initLine("native-stream")
                    + "\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":1,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Hi\"}]}}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":2,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\" —\"}]}}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":3,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\" on?\"}]}}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":4,\"model_call_id\":\"m1\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Hi — on?\"}]}}\n"
                    + "{\"type\":\"retry\",\"subtype\":\"starting\",\"attempt\":1}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":5,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Hi\"}]}}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":6,\"model_call_id\":\"m2\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Hi again.\"}]}}\n"));
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    SessionChatRunner.TurnResult result =
        runner.chat("hi", null, "cursor", tmp.toString(), null, null);

    assertEquals("Hi — on?", result.assistantText());
    List<ChatDisplayEvent> assistants =
        seen.stream().filter(event -> "assistant".equals(event.type())).toList();
    assertEquals(List.of("Hi", " —", " on?", "Hi — on?"), assistants.stream().map(ChatDisplayEvent::text).toList());
    assertEquals(1, assistants.stream().map(event -> event.toCard().get("id")).distinct().count());
    assertEquals(
        "Hi — on?",
        store.get("cursor:native-stream").events().stream()
            .filter(row -> "assistant".equals(row.get("role")))
            .reduce((a, b) -> b)
            .orElseThrow()
            .get("text"));
  }

  @Test
  void streamedThinkingDeltasAreLiveAndStayOutOfAssistantText() throws Exception {
    when(cursor.spawn(any()))
        .thenReturn(
            catSpec(
                initLine("native-think")
                    + "\n"
                    + "{\"type\":\"thinking\",\"subtype\":\"delta\",\"text\":\"先看代码\",\"timestamp_ms\":1}\n"
                    + "{\"type\":\"thinking\",\"subtype\":\"delta\",\"text\":\"再改\",\"timestamp_ms\":2}\n"
                    + "{\"type\":\"thinking\",\"subtype\":\"completed\",\"timestamp_ms\":3}\n"
                    + "{\"type\":\"assistant\",\"timestamp_ms\":4,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"好\"}]}}\n"));
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    SessionChatRunner.TurnResult result =
        runner.chat("看一下", null, "cursor", tmp.toString(), null, null);

    assertEquals("好", result.assistantText());
    List<ChatDisplayEvent> thoughts =
        seen.stream().filter(event -> "thinking".equals(event.type())).toList();
    assertEquals(List.of("先看代码", "再改"), thoughts.stream().map(ChatDisplayEvent::text).toList());
    assertEquals(1, thoughts.stream().map(event -> event.toCard().get("id")).distinct().count());
    assertTrue(
        store.get("cursor:native-think").events().stream()
            .noneMatch(row -> "thinking".equals(row.get("role"))));
  }

  @Test
  void qoderStreamEventDeltasRenderLiveThinkingAndText() throws Exception {
    when(cursor.spawn(any()))
        .thenReturn(
            catSpec(
                initLine("native-qoder-stream")
                    + "\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"先看\"}}}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"代码\"}}}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"message_stop\"}}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":\"好\"}}}\n"
                    + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"好\"}\n"));
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    SessionChatRunner.TurnResult result =
        runner.chat("看一下", null, "cursor", tmp.toString(), null, null);

    assertEquals("好", result.assistantText());
    List<ChatDisplayEvent> thoughts =
        seen.stream().filter(event -> "thinking".equals(event.type())).toList();
    assertEquals(List.of("先看", "代码"), thoughts.stream().map(ChatDisplayEvent::text).toList());
    assertEquals(1, thoughts.stream().map(event -> event.toCard().get("id")).distinct().count());
    assertTrue(
        store.get("cursor:native-qoder-stream").events().stream()
            .noneMatch(row -> "thinking".equals(row.get("role"))));
  }

  @Test
  void assistantTextBeforeToolIsPersistedBeforeTool() throws Exception {
    when(cursor.spawn(any()))
        .thenReturn(
            catSpec(
                initLine("native-text-tool-text")
                    + "\n"
                    + streamEventTextDelta("I'll read all three files in parallel.")
                    + "\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"call-read\",\"name\":\"Read\",\"input\":{\"file_path\":\"README.md\"}}}}\n"
                    + "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"call-read\",\"content\":\"file body\",\"tool_use_result\":{\"exitCode\":0}}]}}\n"
                    + streamEventTextDelta("Done reading.")
                    + "\n"
                    + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"I'll read all three files in parallel.\\nDone reading.\"}\n"));

    SessionChatRunner.TurnResult result =
        runner.chat("inspect", null, "cursor", tmp.toString(), null, null);

    assertEquals("I'll read all three files in parallel.\nDone reading.", result.assistantText());
    SessionSnapshot snap = store.get("cursor:native-text-tool-text");
    assertEquals(
        List.of("user", "assistant", "tool", "tool", "assistant"),
        snap.events().stream().map(row -> String.valueOf(row.get("role"))).toList());
    assertEquals("I'll read all three files in parallel.", snap.events().get(1).get("text"));
    assertEquals("Read", snap.events().get(2).get("tool"));
    assertEquals("Done reading.", snap.events().get(4).get("text"));
    assertFalse(snap.events().get(1).get("id").equals(snap.events().get(4).get("id")));
  }

  @Test
  void persistHappensWithoutDisplaySubscriber() throws Exception {
    when(cursor.spawn(any())).thenReturn(catSpec(askThenSkip("native-ask", "先按两者都要")));

    runner.chat("做可视化", null, "cursor", tmp.toString(), "ask", null);

    SessionSnapshot snap = store.get("native-ask");
    assertEquals("user", snap.events().getFirst().get("role"));
    assertEquals("askQuestion", snap.events().get(1).get("tool"));
    assertTrue(snap.events().get(1).get("questions") instanceof List<?> q && !q.isEmpty());
    assertEquals(Boolean.TRUE, snap.events().get(1).get("skipped"));
    assertTrue(snap.activity().startsWith("等待用户回答"));
    assertTrue(Files.isRegularFile(tmp.resolve("sessions").resolve("native-ask.ndjson")));
    assertFalse(String.valueOf(snap.events()).contains("ndjson"));
  }

  @Test
  void stopThenNextPromptResumesSameNativeId() throws Exception {
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              return catSpec(initAndResult("native-9", "第一轮"));
            });
    when(cursor.resume(any()))
        .thenAnswer(
            inv -> {
              resumes.add(inv.getArgument(0));
              return catSpec(initAndResult("native-9", "第二轮"));
            });

    SessionChatRunner.TurnResult first =
        runner.chat("hello", null, "cursor", tmp.toString(), null, null);
    assertEquals("cursor:native-9", first.workerId());
    runner.stop(first.workerId());
    SessionChatRunner.TurnResult second =
        runner.chat("again", first.workerId(), null, tmp.toString(), null, null);

    assertEquals("cursor:native-9", second.workerId());
    assertEquals(1, spawns.size());
    assertEquals(1, resumes.size());
    assertEquals("native-9", resumes.getFirst().nativeSessionId());
    assertEquals("again", resumes.getFirst().prompt());
  }

  @Test
  void createWithoutCwdLeavesWorkspaceUnsetAndChatUsesHome() throws Exception {
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              return catSpec(initAndResult("native-home", "好"));
            });

    SessionRecord rec = runner.create("cursor", null, null, null);
    assertEquals("", rec.cwd());

    runner.chat("hello", SessionStore.refOf(rec), "cursor", null, null, null);

    assertEquals(1, spawns.size());
    assertEquals(
        Path.of(System.getProperty("user.home")).toAbsolutePath().normalize(),
        spawns.getFirst().cwd());
    assertEquals("", store.find("cursor:native-home").cwd());
  }

  @Test
  void firstTurnNamesSessionViaHiddenAskSpawn() throws Exception {
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(cursor);
    runner = new SessionChatRunner(store, registry, new LlmSessionNamer(store, registry));
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              WorkerTypes.SpawnRequest req = inv.getArgument(0);
              spawns.add(req);
              if ("ask".equals(req.cliMode()) && "composer-2.5".equals(req.model())) {
                return catSpec(initAndResult("title-native", "实现数字截断"));
              }
              return catSpec(initAndResult("native-named", "好"));
            });

    SessionChatRunner.TurnResult result =
        runner.chat("实现 truncate_number 并补测试", null, "cursor", tmp.toString(), null, null);

    assertEquals("cursor:native-named", result.workerId());
    String title = waitTitle(result.workerId(), "实现数字截断");
    assertEquals("实现数字截断", title);
    assertEquals(2, spawns.size());
    assertEquals("ask", spawns.get(1).cliMode());
    assertEquals("composer-2.5", spawns.get(1).model());
    assertEquals(1, store.list().size());
  }

  @Test
  void stopKillsLiveProcessThenResumeUsesSameId() throws Exception {
    CountDownLatch started = new CountDownLatch(1);
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              Path out = tmp.resolve("slow-init.jsonl");
              Files.writeString(out, initLine("native-live") + "\n", StandardCharsets.UTF_8);
              return new WorkerTypes.SpawnSpec(
                  List.of(
                      "sh",
                      "-c",
                      "cat '" + out.toAbsolutePath() + "'; kill -s 0 $$; sleep 30"),
                  tmp);
            });
    when(cursor.resume(any()))
        .thenAnswer(
            inv -> {
              resumes.add(inv.getArgument(0));
              return catSpec(initAndResult("native-live", "续上"));
            });

    AtomicReference<SessionChatRunner.TurnResult> first = new AtomicReference<>();
    Thread turn =
        new Thread(
            () -> {
              started.countDown();
              first.set(runner.chat("slow", null, "cursor", tmp.toString(), null, null));
            });
    turn.start();
    assertTrue(started.await(5, TimeUnit.SECONDS));
    long deadline = System.currentTimeMillis() + 5_000;
    SessionRecord bound = null;
    while (System.currentTimeMillis() < deadline) {
      bound =
          store.list().stream()
              .filter(rec -> rec.workerId() != null && rec.workerId().contains("native-live"))
              .findFirst()
              .orElse(null);
      if (bound != null) {
        break;
      }
      Thread.sleep(50);
    }
    assertTrue(bound != null && "cursor:native-live".equals(bound.workerId()));
    runner.stop(bound.workerId());
    turn.join(5_000);
    assertFalse(turn.isAlive());

    SessionChatRunner.TurnResult second =
        runner.chat("continue", "cursor:native-live", null, tmp.toString(), null, null);
    assertEquals("cursor:native-live", second.workerId());
    assertEquals(1, resumes.size());
    assertEquals("native-live", resumes.getFirst().nativeSessionId());
  }

  @Test
  void codexAgentMessageBecomesAssistantText() throws Exception {
    SubAgent codex = mockCodex();
    when(codex.spawn(any()))
        .thenReturn(
            catSpec(
                "{\"type\":\"thread.started\",\"thread_id\":\"01a01a53-f32e-7360-b030-f8fc4d0e134c\"}\n"
                    + "{\"type\":\"item.completed\",\"item\":{\"id\":\"item_0\",\"type\":\"agent_message\",\"text\":\"I'm briefly loading the workspace workflow skill.\"}}\n"
                    + "{\"type\":\"item.completed\",\"item\":{\"id\":\"item_1\",\"type\":\"agent_message\",\"text\":\"Hi! What are we working on today?\"}}\n"
                    + "{\"type\":\"turn.completed\"}\n"));
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(codex);
    runner = new SessionChatRunner(store, registry);

    SessionChatRunner.TurnResult result = runner.chat("hi", null, "codex", tmp.toString(), null, null);

    assertEquals("codex:01a01a53-f32e-7360-b030-f8fc4d0e134c", result.workerId());
    assertEquals("Hi! What are we working on today?", result.assistantText());
    SessionSnapshot snap = store.get("codex:01a01a53-f32e-7360-b030-f8fc4d0e134c");
    assertEquals(
        "Hi! What are we working on today?",
        snap.events().stream()
            .filter(row -> "assistant".equals(row.get("role")))
            .reduce((a, b) -> b)
            .orElseThrow()
            .get("text"));
  }

  @Test
  void codexAppServerCompletionKeepsOneAssistantIdentityAndOnePersistedMessage() throws Exception {
    SubAgent codex = mockCodex();
    when(codex.spawn(any()))
        .thenReturn(
            catSpec(
                "{\"method\":\"thread/started\",\"params\":{\"thread\":{\"id\":\"thread-app-stream\"}}}\n"
                    + "{\"method\":\"item/started\",\"params\":{\"thread\":{\"id\":\"thread-app-stream\"},\"turn\":{\"id\":\"turn-app-stream\"},\"startedAtMs\":1,\"item\":{\"id\":\"message-app-stream\",\"type\":\"agentMessage\",\"text\":\"\"}}}\n"
                    + "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-app-stream\",\"turnId\":\"turn-app-stream\",\"itemId\":\"message-app-stream\",\"delta\":\"Hello\"}}\n"
                    + "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-app-stream\",\"turnId\":\"turn-app-stream\",\"itemId\":\"message-app-stream\",\"delta\":\" \"}}\n"
                    + "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-app-stream\",\"turnId\":\"turn-app-stream\",\"itemId\":\"message-app-stream\",\"delta\":\"world\"}}\n"
                    + "{\"method\":\"item/completed\",\"params\":{\"threadId\":\"thread-app-stream\",\"turnId\":\"turn-app-stream\",\"item\":{\"id\":\"message-app-stream\",\"type\":\"agentMessage\",\"text\":\"Hello world\"}}}\n"
                    + "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"thread-app-stream\",\"turnId\":\"turn-app-stream\"}}\n"));
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(codex);
    runner = new SessionChatRunner(store, registry);
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    SessionChatRunner.TurnResult result = runner.chat("hi", null, "codex", tmp.toString(), null, null);

    assertEquals("codex:thread-app-stream", result.workerId());
    assertEquals("Hello world", result.assistantText());
    List<ChatDisplayEvent> liveAssistant =
        seen.stream().filter(event -> "assistant".equals(event.type())).toList();
    assertEquals(List.of("Hello", " ", "world", "Hello world"),
        liveAssistant.stream().map(ChatDisplayEvent::text).toList());
    assertEquals(1, liveAssistant.stream().map(event -> event.toCard().get("id")).distinct().count());
    List<java.util.Map<String, Object>> persistedAssistant =
        store.get("codex:thread-app-stream").events().stream()
            .filter(row -> "assistant".equals(row.get("role")))
            .toList();
    assertEquals(1, persistedAssistant.size());
    assertEquals("Hello world", persistedAssistant.getFirst().get("text"));
    assertEquals(liveAssistant.getFirst().toCard().get("id"), persistedAssistant.getFirst().get("id"));
  }

  @Test
  void persistentSessionIsReusedAcrossTurnsAndStreamsDeltas() throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> output = new LinkedBlockingQueue<>();
    FakePersistentSession session = new FakePersistentSession(output);
    when(qoder.createPersistentSession(any())).thenReturn(session);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);
    List<ChatDisplayEvent> seen = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> seen.add(event));

    output.put(initLine("native-persist"));
    output.put(streamEventThinkingDelta("思考1"));
    output.put(streamEventTextDelta("答1"));
    output.put("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"答1\"}");

    SessionChatRunner.TurnResult first =
        runner.chat("问题1", null, "qodercli", tmp.toString(), null, null);

    assertEquals("qodercli:native-persist", first.workerId());
    assertEquals("答1", first.assistantText());
    assertEquals(List.of("问题1"), session.sent);
    List<ChatDisplayEvent> firstThoughts =
        seen.stream().filter(e -> "thinking".equals(e.type())).toList();
    assertEquals(1, firstThoughts.size());
    assertEquals("思考1", firstThoughts.getFirst().text());

    output.put(streamEventTextDelta("答2"));
    output.put("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"答2\"}");

    SessionChatRunner.TurnResult second =
        runner.chat("问题2", first.workerId(), null, tmp.toString(), null, null);

    assertEquals("qodercli:native-persist", second.workerId());
    assertEquals("答2", second.assistantText());
    assertEquals(List.of("问题1", "问题2"), session.sent);
    verify(qoder, times(1)).createPersistentSession(any());
  }

  @Test
  void persistentNativeIdBindsThePendingLoopSessionBeforeTheFirstTurnEvent() throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> output = new LinkedBlockingQueue<>();
    FakePersistentSession session = new FakePersistentSession(output, "native-bound");
    when(qoder.createPersistentSession(any())).thenReturn(session);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);
    output.put("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"done\"}");

    SessionChatRunner.TurnResult result =
        runner.chat("bind me", null, "qodercli", tmp.toString(), "ask", "model-a");

    assertEquals("qodercli:native-bound", result.workerId());
    WorkerTypes.PersistentSessionRequest request =
        org.mockito.Mockito.mockingDetails(qoder).getInvocations().stream()
            .filter(invocation -> "createPersistentSession".equals(invocation.getMethod().getName()))
            .map(invocation -> (WorkerTypes.PersistentSessionRequest) invocation.getArgument(0))
            .findFirst()
            .orElseThrow();
    assertEquals("ask", request.mode());
    assertEquals("model-a", request.model());
  }

  @Test
  void startupFailureBeforeAnAppServerTurnFallsBackToOneShotExec() throws Exception {
    SubAgent codex = mockCodex();
    when(codex.supportsPersistentSession()).thenReturn(true);
    when(codex.createPersistentSession(any())).thenThrow(new IOException("initialize failed"));
    when(codex.spawn(any())).thenReturn(catSpec(initAndResult("native-fallback", "exec reply")));
    when(codex.parseLine(any()))
        .thenAnswer(
            invocation -> {
              String line = invocation.getArgument(0);
              if (line.contains("\"subtype\":\"init\"")) {
                return Optional.of(
                    new WorkerTypes.StreamEvent("thread.started", "native-fallback", false, false));
              }
              if (line.contains("\"type\":\"result\"")) {
                return Optional.of(
                    new WorkerTypes.StreamEvent("result", null, true, false, "exec reply"));
              }
              return Optional.empty();
            });
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(codex);
    runner = new SessionChatRunner(store, registry);

    SessionChatRunner.TurnResult result =
        runner.chat("continue", null, "codex", tmp.toString(), null, null);

    assertEquals("codex:native-fallback", result.workerId());
    assertEquals("exec reply", result.assistantText());
  }

  @Test
  void samePersistentSessionSerializesConcurrentChatsUntilTheFirstTurnCompletes() throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> output = new LinkedBlockingQueue<>();
    FakePersistentSession session = new FakePersistentSession(output, "native-serial");
    when(qoder.createPersistentSession(any())).thenReturn(session);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);

    CompletableFuture<SessionChatRunner.TurnResult> first =
        CompletableFuture.supplyAsync(
            () -> runner.chat("first", null, "qodercli", tmp.toString(), null, null));
    assertTrue(session.awaitSends(1, 1, TimeUnit.SECONDS));
    CompletableFuture<SessionChatRunner.TurnResult> second =
        CompletableFuture.supplyAsync(
            () -> runner.chat("second", "qodercli:native-serial", null, tmp.toString(), null, null));
    assertFalse(session.awaitSends(2, 150, TimeUnit.MILLISECONDS));

    output.put("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"first reply\"}");
    assertEquals("first reply", first.get(1, TimeUnit.SECONDS).assistantText());
    assertTrue(session.awaitSends(2, 1, TimeUnit.SECONDS));
    output.put("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"second reply\"}");
    assertEquals("second reply", second.get(1, TimeUnit.SECONDS).assistantText());
    assertEquals(List.of("first", "second"), session.sent);
  }

  @Test
  void stopInterruptsPersistentTurnAndUnblocksTheWaitingChat() throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> output = new LinkedBlockingQueue<>();
    FakePersistentSession session =
        new FakePersistentSession(
            output,
            "native-interrupt",
            "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"interrupted\"}");
    when(qoder.createPersistentSession(any())).thenReturn(session);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);

    CompletableFuture<SessionChatRunner.TurnResult> waiting =
        CompletableFuture.supplyAsync(
            () -> runner.chat("wait", null, "qodercli", tmp.toString(), null, null));
    assertTrue(session.awaitSends(1, 1, TimeUnit.SECONDS));

    runner.stop("qodercli:native-interrupt");

    assertEquals("interrupted", waiting.get(1, TimeUnit.SECONDS).assistantText());
    assertTrue(session.interrupted);
    assertTrue(session.isAlive());
  }

  @Test
  void deleteClosesActivePersistentTurnBeforeRemovingItsStoreAndKeepsAnotherSessionUsable()
      throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> survivorOutput = new LinkedBlockingQueue<>();
    FakePersistentSession survivor = new FakePersistentSession(survivorOutput, "native-survivor");
    BlockingQueue<String> deletedOutput = new LinkedBlockingQueue<>();
    FakePersistentSession deleted =
        new FakePersistentSession(
            deletedOutput,
            "native-delete",
            "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"interrupted\"}");
    when(qoder.createPersistentSession(any())).thenReturn(survivor, deleted);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);

    survivorOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"first reply\"}");
    SessionChatRunner.TurnResult first =
        runner.chat("first", null, "qodercli", tmp.toString(), null, null);
    CompletableFuture<SessionChatRunner.TurnResult> active =
        CompletableFuture.supplyAsync(
            () -> runner.chat("delete me", null, "qodercli", tmp.toString(), null, null));
    assertTrue(deleted.awaitSends(1, 1, TimeUnit.SECONDS));

    runner.deleteSession("qodercli:native-delete");

    assertEquals("interrupted", active.get(1, TimeUnit.SECONDS).assistantText());
    assertTrue(deleted.interrupted);
    assertFalse(deleted.isAlive());
    assertTrue(store.find("qodercli:native-delete") == null);
    survivorOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"still works\"}");
    assertEquals(
        "still works",
        runner
            .chat("again", first.workerId(), null, tmp.toString(), null, null)
            .assistantText());
    assertTrue(survivor.isAlive());
  }

  @Test
  void deleteByPendingAliasWaitsForFirstTurnNativeBindingBeforeRemovingEveryAlias()
      throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BindingRacePersistentSession racing = new BindingRacePersistentSession("native-race");
    BlockingQueue<String> replacementOutput = new LinkedBlockingQueue<>();
    FakePersistentSession replacement =
        new FakePersistentSession(replacementOutput, "native-race");
    when(qoder.createPersistentSession(any())).thenReturn(racing, replacement);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);

    CompletableFuture<SessionChatRunner.TurnResult> active =
        CompletableFuture.supplyAsync(
            () -> runner.chat("bind while deleting", null, "qodercli", tmp.toString(), "ask", null));
    assertTrue(racing.nativeIdRequested.await(1, TimeUnit.SECONDS));
    String pending = store.list().getFirst().pending();

    CompletableFuture<Void> deleting =
        CompletableFuture.runAsync(() -> runner.deleteSession(pending));
    assertTrue(racing.sendEntered.await(1, TimeUnit.SECONDS));

    assertThrows(TimeoutException.class, () -> deleting.get(150, TimeUnit.MILLISECONDS));
    assertEquals("qodercli:native-race", store.find(pending).workerId());
    racing.allowSendFailure.countDown();
    assertThrows(java.util.concurrent.ExecutionException.class, () -> active.get(1, TimeUnit.SECONDS));
    deleting.get(1, TimeUnit.SECONDS);

    assertTrue(store.find(pending) == null);
    assertTrue(store.find("qodercli:native-race") == null);
    replacementOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"replacement works\"}");
    assertEquals(
        "replacement works",
        runner.chat("new session", null, "qodercli", tmp.toString(), null, null).assistantText());
    assertEquals(List.of("new session"), replacement.sent);
  }

  @Test
  void deleteWhilePersistentSessionIsBeingCreatedClosesItBeforeRegistration() throws Exception {
    DeleteObservedSessionStore observedStore = new DeleteObservedSessionStore(tmp);
    store = observedStore;
    SubAgent qoder = mockPersistentQoderCli();
    CountDownLatch createEntered = new CountDownLatch(1);
    CountDownLatch releaseCreate = new CountDownLatch(1);
    BlockingQueue<String> abandonedOutput = new LinkedBlockingQueue<>();
    abandonedOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"too late\"}");
    FakePersistentSession abandoned =
        new FakePersistentSession(abandonedOutput, "native-create-race");
    BlockingQueue<String> replacementOutput = new LinkedBlockingQueue<>();
    FakePersistentSession replacement =
        new FakePersistentSession(replacementOutput, "native-create-race");
    when(qoder.createPersistentSession(any()))
        .thenAnswer(
            invocation -> {
              createEntered.countDown();
              assertTrue(releaseCreate.await(2, TimeUnit.SECONDS));
              return abandoned;
            })
        .thenReturn(replacement);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    runner = new SessionChatRunner(store, registry);

    CompletableFuture<SessionChatRunner.TurnResult> active =
        CompletableFuture.supplyAsync(
            () -> runner.chat("create while deleting", null, "qodercli", tmp.toString(), null, null));
    assertTrue(createEntered.await(1, TimeUnit.SECONDS));
    String pending = store.list().getFirst().pending();
    CompletableFuture<Void> deleting =
        CompletableFuture.runAsync(
            () -> {
              observedStore.observeDeletionOnCurrentThread();
              runner.deleteSession(pending);
            });
    assertTrue(observedStore.deleteLookup.await(1, TimeUnit.SECONDS));
    assertThrows(TimeoutException.class, () -> deleting.get(150, TimeUnit.MILLISECONDS));

    releaseCreate.countDown();

    assertThrows(java.util.concurrent.ExecutionException.class, () -> active.get(1, TimeUnit.SECONDS));
    deleting.get(1, TimeUnit.SECONDS);
    assertFalse(abandoned.isAlive());
    assertTrue(abandoned.sent.isEmpty());
    assertTrue(store.find(pending) == null);
    assertTrue(store.find("qodercli:native-create-race") == null);

    replacementOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"future works\"}");
    assertEquals(
        "future works",
        runner.chat("future session", null, "qodercli", tmp.toString(), null, null).assistantText());
    assertEquals(List.of("future session"), replacement.sent);
  }

  @Test
  void deleteAfterCreationCheckRemovesTheSessionPublishedDuringTheRegistrationRace()
      throws Exception {
    SubAgent qoder = mockPersistentQoderCli();
    BlockingQueue<String> abandonedOutput = new LinkedBlockingQueue<>();
    abandonedOutput.put(
        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"too late\"}");
    FakePersistentSession abandoned =
        new FakePersistentSession(abandonedOutput, "native-register-race");
    when(qoder.createPersistentSession(any())).thenReturn(abandoned);
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(qoder);
    RegistrationRaceRunner racingRunner = new RegistrationRaceRunner(store, registry);
    runner = racingRunner;

    CompletableFuture<SessionChatRunner.TurnResult> active =
        CompletableFuture.supplyAsync(
            () -> runner.chat("register while deleting", null, "qodercli", tmp.toString(), null, null));
    assertTrue(racingRunner.beforeRegistration.await(1, TimeUnit.SECONDS));
    String pending = store.list().getFirst().pending();
    CompletableFuture<Void> deleting =
        CompletableFuture.runAsync(() -> runner.deleteSession(pending));
    assertTrue(racingRunner.deletionMarked.await(1, TimeUnit.SECONDS));
    assertThrows(TimeoutException.class, () -> deleting.get(150, TimeUnit.MILLISECONDS));

    racingRunner.allowRegistration.countDown();

    assertThrows(java.util.concurrent.ExecutionException.class, () -> active.get(1, TimeUnit.SECONDS));
    deleting.get(1, TimeUnit.SECONDS);
    assertFalse(abandoned.isAlive());
    assertTrue(abandoned.sent.isEmpty());
    assertTrue(store.find(pending) == null);
    assertTrue(store.find("qodercli:native-register-race") == null);
  }

  private String waitTitle(String workerId, String expected) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 5_000;
    String title = "";
    while (System.currentTimeMillis() < deadline) {
      SessionRecord rec = store.find(workerId);
      title = rec == null || rec.title() == null ? "" : rec.title();
      if (expected.equals(title)) {
        return title;
      }
      Thread.sleep(50);
    }
    return title;
  }

  private WorkerTypes.SpawnSpec catSpec(String body) throws Exception {
    Path out = Files.createTempFile(tmp, "cli", ".txt");
    Files.writeString(out, body, StandardCharsets.UTF_8);
    return new WorkerTypes.SpawnSpec(List.of("cat", out.toString()), tmp);
  }

  private static String initAndResult(String sessionId, String result) {
    return initLine(sessionId)
        + "\n"
        + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\""
        + result
        + "\"}\n";
  }

  private static String askThenSkip(String sessionId, String result) {
    return initLine(sessionId)
        + "\n"
        + "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"范围？\",\"options\":[{\"id\":\"dag\",\"label\":\"任务 DAG\"}]}]},\"toolCallId\":\"c-ask\"}}}\n"
        + "{\"type\":\"interaction_query\",\"subtype\":\"response\",\"query_type\":\"askQuestionInteractionQuery\",\"response\":{\"askQuestionInteractionResponse\":{\"toolCallId\":\"c-ask\",\"result\":{\"error\":{\"errorMessage\":\"skipped\"}}}}}\n"
        + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\""
        + result
        + "\"}\n";
  }

  private static String initLine(String sessionId) {
    return "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"" + sessionId + "\"}";
  }

  private static SubAgent mockCodex() {
    SubAgent codex = mock(SubAgent.class);
    CodexSubAgent real = new CodexSubAgent("/none");
    when(codex.kind()).thenReturn("codex");
    when(codex.discover())
        .thenReturn(Optional.of(new WorkerTypes.Discovered("codex", Path.of("/bin/true"))));
    when(codex.selectableAsSub()).thenReturn(true);
    when(codex.parseLine(any())).thenAnswer(inv -> real.parseLine(inv.getArgument(0)));
    when(codex.formatWorkerId(any())).thenAnswer(inv -> "codex:" + inv.getArgument(0));
    when(codex.parseNativeId(any())).thenAnswer(inv -> real.parseNativeId(inv.getArgument(0)));
    return codex;
  }

  private static SubAgent mockCursor() {
    SubAgent cursor = mock(SubAgent.class);
    CursorSubAgent real = new CursorSubAgent("/none");
    when(cursor.kind()).thenReturn("cursor");
    when(cursor.discover())
        .thenReturn(Optional.of(new WorkerTypes.Discovered("cursor", Path.of("/bin/true"))));
    when(cursor.selectableAsSub()).thenReturn(true);
    when(cursor.parseLine(any())).thenAnswer(inv -> real.parseLine(inv.getArgument(0)));
    when(cursor.formatWorkerId(any())).thenAnswer(inv -> "cursor:" + inv.getArgument(0));
    when(cursor.parseNativeId(any())).thenAnswer(inv -> real.parseNativeId(inv.getArgument(0)));
    return cursor;
  }

  private static SubAgent mockPersistentQoderCli() {
    SubAgent qoder = mock(SubAgent.class);
    QoderCliSubAgent real = new QoderCliSubAgent("/none");
    when(qoder.kind()).thenReturn("qodercli");
    when(qoder.discover())
        .thenReturn(Optional.of(new WorkerTypes.Discovered("qodercli", Path.of("/bin/true"))));
    when(qoder.selectableAsSub()).thenReturn(true);
    when(qoder.supportsPersistentSession()).thenReturn(true);
    when(qoder.parseLine(any())).thenAnswer(inv -> real.parseLine(inv.getArgument(0)));
    when(qoder.formatWorkerId(any())).thenAnswer(inv -> "qodercli:" + inv.getArgument(0));
    when(qoder.parseNativeId(any())).thenAnswer(inv -> real.parseNativeId(inv.getArgument(0)));
    return qoder;
  }

  private static String streamEventThinkingDelta(String text) {
    return "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"" + text + "\"}}}";
  }

  private static String streamEventTextDelta(String text) {
    return "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"" + text + "\"}}}";
  }

  private static final class FakePersistentSession implements PersistentSession {
    private final BlockingQueue<String> lines;
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final String nativeSessionId;
    private final String interruptLine;
    private volatile boolean interrupted;
    private volatile boolean alive = true;

    FakePersistentSession(BlockingQueue<String> lines) {
      this(lines, "", null);
    }

    FakePersistentSession(BlockingQueue<String> lines, String nativeSessionId) {
      this(lines, nativeSessionId, null);
    }

    FakePersistentSession(BlockingQueue<String> lines, String nativeSessionId, String interruptLine) {
      this.lines = lines;
      this.nativeSessionId = nativeSessionId;
      this.interruptLine = interruptLine;
    }

    @Override
    public void send(String prompt) {
      sent.add(prompt);
      synchronized (sent) {
        sent.notifyAll();
      }
    }

    @Override
    public String nextLine() throws IOException {
      try {
        return lines.take();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("interrupted", e);
      }
    }

    @Override
    public boolean isAlive() {
      return alive;
    }

    @Override
    public String nativeSessionId() {
      return nativeSessionId;
    }

    @Override
    public void interrupt() {
      interrupted = true;
      if (interruptLine != null) {
        lines.offer(interruptLine);
      }
    }

    boolean awaitSends(int expected, long timeout, TimeUnit unit) throws InterruptedException {
      long deadline = System.nanoTime() + unit.toNanos(timeout);
      synchronized (sent) {
        while (sent.size() < expected) {
          long remaining = deadline - System.nanoTime();
          if (remaining <= 0) {
            return false;
          }
          TimeUnit.NANOSECONDS.timedWait(sent, remaining);
        }
        return true;
      }
    }

    @Override
    public void close() {
      interrupt();
      alive = false;
    }
  }

  private static final class BindingRacePersistentSession implements PersistentSession {
    private final String nativeSessionId;
    private final CountDownLatch nativeIdRequested = new CountDownLatch(1);
    private final CountDownLatch releaseNativeId = new CountDownLatch(1);
    private final CountDownLatch sendEntered = new CountDownLatch(1);
    private final CountDownLatch allowSendFailure = new CountDownLatch(1);
    private volatile boolean alive = true;

    BindingRacePersistentSession(String nativeSessionId) {
      this.nativeSessionId = nativeSessionId;
    }

    @Override
    public void send(String prompt) throws IOException {
      sendEntered.countDown();
      try {
        if (!allowSendFailure.await(2, TimeUnit.SECONDS)) {
          throw new IOException("timed out waiting to fail send");
        }
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        throw new IOException("send interrupted", failure);
      }
      throw new IOException("session closed while binding");
    }

    @Override
    public String nextLine() {
      return null;
    }

    @Override
    public boolean isAlive() {
      return alive;
    }

    @Override
    public String nativeSessionId() {
      nativeIdRequested.countDown();
      try {
        if (!releaseNativeId.await(2, TimeUnit.SECONDS)) {
          throw new IllegalStateException("timed out waiting to bind native ID");
        }
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(failure);
      }
      return nativeSessionId;
    }

    @Override
    public void close() {
      alive = false;
      releaseNativeId.countDown();
      try {
        if (!sendEntered.await(2, TimeUnit.SECONDS)) {
          throw new IllegalStateException("turn did not reach send after native binding");
        }
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(failure);
      }
    }
  }

  private static final class DeleteObservedSessionStore extends SessionStore {
    private final CountDownLatch deleteLookup = new CountDownLatch(1);
    private volatile Thread deletionThread;

    DeleteObservedSessionStore(Path home) {
      super(home);
    }

    void observeDeletionOnCurrentThread() {
      deletionThread = Thread.currentThread();
    }

    @Override
    public SessionRecord find(String ref) {
      SessionRecord found = super.find(ref);
      if (Thread.currentThread() == deletionThread) {
        deleteLookup.countDown();
      }
      return found;
    }
  }

  private static final class RegistrationRaceRunner extends SessionChatRunner {
    private final CountDownLatch beforeRegistration = new CountDownLatch(1);
    private final CountDownLatch allowRegistration = new CountDownLatch(1);
    private final CountDownLatch deletionMarked = new CountDownLatch(1);

    RegistrationRaceRunner(SessionStore sessions, SubAgentRegistry subs) {
      super(sessions, subs);
    }

    @Override
    void beforePersistentSessionRegistration(SessionRecord rec) {
      beforeRegistration.countDown();
      try {
        if (!allowRegistration.await(2, TimeUnit.SECONDS)) {
          throw new IllegalStateException("registration was not released");
        }
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(failure);
      }
    }

    @Override
    void afterSessionDeletionMarked(SessionRecord rec) {
      deletionMarked.countDown();
    }
  }
}
