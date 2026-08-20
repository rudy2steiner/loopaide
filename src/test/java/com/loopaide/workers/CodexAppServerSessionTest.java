package com.loopaide.workers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.codex.appserver.CodexClient;
import com.loopaide.codex.appserver.CodexClientOptions;
import com.loopaide.codex.appserver.transport.CodexTransport;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class CodexAppServerSessionTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void startsThreadQueuesRawTurnNotificationsInOrder() throws Exception {
    FakeTransport transport = new FakeTransport();
    respondNormally(transport, "thread-new", true);
    CodexClientManager manager = new CodexClientManager(() -> client(transport));

    CodexAppServerSession session =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), "gpt-5", null, "ask"));
    session.send("inspect this repository");

    assertEquals("thread-new", session.nativeSessionId());
    assertEquals(
        List.of(
            "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-new\",\"turnId\":\"turn-1\",\"itemId\":\"item-1\",\"delta\":\"Hello\"}}",
            "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"thread-new\",\"turnId\":\"turn-1\"}}"),
        List.of(session.nextLine(), session.nextLine()));
    assertEquals(
        List.of("initialize", "initialized", "thread/start", "turn/start"),
        methods(transport.sentMessages()));
  }

  @Test
  void resumesSavedNativeThreadInsteadOfStartingAnother() throws Exception {
    FakeTransport transport = new FakeTransport();
    respondNormally(transport, "thread-saved", false);
    CodexClientManager manager = new CodexClientManager(() -> client(transport));

    CodexAppServerSession session =
        manager.open(
            new WorkerTypes.PersistentSessionRequest(
                Path.of("/workspace"), "gpt-5", "thread-saved", "plan"));

    assertEquals("thread-saved", session.nativeSessionId());
    List<JsonNode> messages = json(transport.sentMessages());
    assertEquals("thread/resume", messages.get(2).path("method").asText());
    assertEquals("thread-saved", messages.get(2).path("params").path("threadId").asText());
    assertEquals("/workspace", messages.get(2).path("params").path("cwd").asText());
    assertEquals("gpt-5", messages.get(2).path("params").path("model").asText());
  }

  @Test
  void interruptSendsTurnInterruptWithoutClosingSharedManager() throws Exception {
    FakeTransport transport = new FakeTransport();
    respondNormally(transport, "thread-stop", false);
    CodexClientManager manager = new CodexClientManager(() -> client(transport));
    CodexAppServerSession session =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), null));

    session.send("wait here");
    session.interrupt();

    assertEquals(
        List.of("initialize", "initialized", "thread/start", "turn/start", "turn/interrupt"),
        methods(transport.sentMessages()));
    assertEquals(true, session.isAlive());
  }

  @Test
  void startsAReplacementClientAfterADeadClientRejectsATurn() throws Exception {
    FakeTransport first = new FakeTransport();
    respondNormally(first, "thread-first", false);
    FakeTransport second = new FakeTransport();
    respondNormally(second, "thread-second", false);
    AtomicInteger starts = new AtomicInteger();
    CodexClientManager manager =
        new CodexClientManager(() -> client(starts.getAndIncrement() == 0 ? first : second));

    CodexAppServerSession failed =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), null));
    first.fail(new IOException("server exited"));
    assertThrows(IOException.class, () -> failed.send("will fail"));

    CodexAppServerSession replacement =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), null));

    assertEquals("thread-second", replacement.nativeSessionId());
    assertEquals(2, starts.get());
  }

  @Test
  void idleClientDeathRecreatesTheClientAndResumesTheStoredThreadOnThisRequest() throws Exception {
    FakeTransport first = new FakeTransport();
    respondNormally(first, "thread-first", false);
    FakeTransport second = new FakeTransport();
    respondNormally(second, "thread-saved", false);
    AtomicInteger starts = new AtomicInteger();
    CodexClientManager manager =
        new CodexClientManager(() -> client(starts.getAndIncrement() == 0 ? first : second));
    manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), null));
    first.fail(new IOException("idle app-server exit"));

    CodexAppServerSession recovered =
        manager.open(
            new WorkerTypes.PersistentSessionRequest(
                Path.of("/workspace"), "gpt-5", "thread-saved", "ask"));

    assertEquals("thread-saved", recovered.nativeSessionId());
    assertEquals(2, starts.get());
    assertEquals(
        "thread/resume", json(second.sentMessages()).get(2).path("method").asText());
  }

  @Test
  void concurrentSessionsReceiveOnlyTheirOwnRawTurnEvents() throws Exception {
    FakeTransport transport = new FakeTransport();
    AtomicInteger nextThread = new AtomicInteger();
    transport.onSend(
        source -> {
          JsonNode request = read(source);
          String method = request.path("method").asText();
          if ("initialize".equals(method)) {
            respond(transport, request, "{}");
          } else if ("thread/start".equals(method)) {
            String threadId = "thread-" + nextThread.incrementAndGet();
            respond(transport, request, "{\"thread\":{\"id\":\"" + threadId + "\"}}");
          } else if ("turn/start".equals(method)) {
            String threadId = request.path("params").path("threadId").asText();
            String turnId = "turn-" + threadId;
            respond(transport, request, "{\"turn\":{\"id\":\"" + turnId + "\"}}");
            transport.receive(
                "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\""
                    + threadId
                    + "\",\"turnId\":\""
                    + turnId
                    + "\",\"itemId\":\"item-"
                    + threadId
                    + "\",\"delta\":\""
                    + threadId
                    + "\"}}");
            transport.receive(
                "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\""
                    + threadId
                    + "\",\"turnId\":\""
                    + turnId
                    + "\"}}");
          }
        });
    CodexClientManager manager = new CodexClientManager(() -> client(transport));
    CodexAppServerSession left =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace/left"), null));
    CodexAppServerSession right =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace/right"), null));
    CountDownLatch start = new CountDownLatch(1);

    CompletableFuture<Void> leftSend = CompletableFuture.runAsync(() -> sendAfter(start, left, "left"));
    CompletableFuture<Void> rightSend = CompletableFuture.runAsync(() -> sendAfter(start, right, "right"));
    start.countDown();
    leftSend.join();
    rightSend.join();

    assertTrue(left.nextLine().contains("thread-1"));
    assertTrue(left.nextLine().contains("thread-1"));
    assertTrue(right.nextLine().contains("thread-2"));
    assertTrue(right.nextLine().contains("thread-2"));
  }

  @Test
  void closingOneSessionLeavesAnotherSessionUsableOnTheSharedClient() throws Exception {
    FakeTransport transport = new FakeTransport();
    AtomicInteger nextThread = new AtomicInteger();
    respondWithNumberedThreads(transport, nextThread, true);
    CodexClientManager manager = new CodexClientManager(() -> client(transport));
    CodexAppServerSession closed =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace/closed"), null));
    CodexAppServerSession survivor =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace/survivor"), null));

    closed.close();
    survivor.send("still works");

    assertTrue(survivor.isAlive());
    assertTrue(survivor.nextLine().contains("thread-2"));
  }

  @Test
  void interruptQueuesTerminalNotificationWithoutClosingTheSessionClient() throws Exception {
    FakeTransport transport = new FakeTransport();
    transport.onSend(
        source -> {
          JsonNode request = read(source);
          String method = request.path("method").asText();
          if ("initialize".equals(method)) {
            respond(transport, request, "{}");
          } else if ("thread/start".equals(method)) {
            respond(transport, request, "{\"thread\":{\"id\":\"thread-interrupt\"}}");
          } else if ("turn/start".equals(method)) {
            respond(transport, request, "{\"turn\":{\"id\":\"turn-interrupt\"}}");
          } else if ("turn/interrupt".equals(method)) {
            respond(transport, request, "{}");
            transport.receive(
                "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"thread-interrupt\",\"turnId\":\"turn-interrupt\"}}");
          }
        });
    CodexClientManager manager = new CodexClientManager(() -> client(transport));
    CodexAppServerSession session =
        manager.open(new WorkerTypes.PersistentSessionRequest(Path.of("/workspace"), null));

    session.send("wait");
    session.interrupt();

    assertTrue(session.isAlive());
    assertTrue(session.nextLine().contains("turn/completed"));
  }

  private static CodexClient client(FakeTransport transport) {
    return CodexClient.connect(
        transport, CodexClientOptions.builder().requestTimeout(Duration.ofSeconds(1)).build());
  }

  private static void respondNormally(FakeTransport transport, String threadId, boolean completeTurn) {
    transport.onSend(
        source -> {
          JsonNode request = read(source);
          switch (request.path("method").asText()) {
            case "initialize" -> transport.receive("{\"id\":1,\"result\":{}}");
            case "thread/start", "thread/resume" ->
                transport.receive("{\"id\":2,\"result\":{\"thread\":{\"id\":\"" + threadId + "\"}}}");
            case "turn/start" -> {
              transport.receive("{\"id\":3,\"result\":{\"turn\":{\"id\":\"turn-1\"}}}");
              if (completeTurn) {
                transport.receive(
                    "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\""
                        + threadId
                        + "\",\"turnId\":\"turn-1\",\"itemId\":\"item-1\",\"delta\":\"Hello\"}}");
                transport.receive(
                    "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\""
                        + threadId
                        + "\",\"turnId\":\"turn-1\"}}");
              }
            }
            case "turn/interrupt" -> transport.receive("{\"id\":4,\"result\":{}}");
            default -> { }
          }
        });
  }

  private static void respondWithNumberedThreads(
      FakeTransport transport, AtomicInteger nextThread, boolean completeTurns) {
    transport.onSend(
        source -> {
          JsonNode request = read(source);
          String method = request.path("method").asText();
          if ("initialize".equals(method)) {
            respond(transport, request, "{}");
          } else if ("thread/start".equals(method)) {
            String threadId = "thread-" + nextThread.incrementAndGet();
            respond(transport, request, "{\"thread\":{\"id\":\"" + threadId + "\"}}");
          } else if ("turn/start".equals(method)) {
            String threadId = request.path("params").path("threadId").asText();
            String turnId = "turn-" + threadId;
            respond(transport, request, "{\"turn\":{\"id\":\"" + turnId + "\"}}");
            if (completeTurns) {
              transport.receive(
                  "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\""
                      + threadId
                      + "\",\"turnId\":\""
                      + turnId
                      + "\",\"itemId\":\"item-"
                      + threadId
                      + "\",\"delta\":\"ok\"}}");
              transport.receive(
                  "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\""
                      + threadId
                      + "\",\"turnId\":\""
                      + turnId
                      + "\"}}");
            }
          }
        });
  }

  private static void respond(FakeTransport transport, JsonNode request, String result) {
    transport.receive("{\"id\":" + request.path("id").asLong() + ",\"result\":" + result + "}");
  }

  private static void sendAfter(CountDownLatch start, CodexAppServerSession session, String prompt) {
    try {
      if (!start.await(1, TimeUnit.SECONDS)) {
        throw new AssertionError("concurrent send did not start");
      }
      session.send(prompt);
    } catch (Exception failure) {
      throw new RuntimeException(failure);
    }
  }

  private static List<String> methods(List<String> messages) {
    return json(messages).stream().map(message -> message.path("method").asText()).toList();
  }

  private static List<JsonNode> json(List<String> messages) {
    return messages.stream().map(CodexAppServerSessionTest::read).toList();
  }

  private static JsonNode read(String source) {
    try {
      return JSON.readTree(source);
    } catch (Exception failure) {
      throw new AssertionError(failure);
    }
  }

  private static final class FakeTransport implements CodexTransport {
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private volatile Listener listener;
    private volatile Consumer<String> onSend = ignored -> {};
    private volatile boolean alive = true;

    @Override
    public void start(Listener listener) {
      this.listener = listener;
    }

    @Override
    public void send(String message) {
      if (!alive) {
        throw new IllegalStateException("transport is closed");
      }
      sent.add(message);
      onSend.accept(message);
    }

    @Override
    public boolean isAlive() {
      return alive;
    }

    @Override
    public void close() {
      alive = false;
      listener.onClosed(null);
    }

    void fail(Throwable failure) {
      alive = false;
      listener.onClosed(failure);
    }

    void receive(String message) {
      listener.onMessage(message);
    }

    void onSend(Consumer<String> callback) {
      onSend = callback;
    }

    List<String> sentMessages() {
      return new ArrayList<>(sent);
    }
  }
}
