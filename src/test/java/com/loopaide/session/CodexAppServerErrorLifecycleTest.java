package com.loopaide.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.CodexSubAgent;
import com.loopaide.workers.PersistentSession;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CodexAppServerErrorLifecycleTest {

  @TempDir Path temporaryDirectory;

  @Test
  void consumesErrorAndTurnCompletionBeforeStartingAnUnpollutedNextTurn() {
    ScriptedPersistentSession session = new ScriptedPersistentSession();
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(new PersistentCodexAgent(session));
    SessionStore store = new SessionStore(temporaryDirectory);
    SessionChatRunner runner = new SessionChatRunner(store, registry);
    List<ChatDisplayEvent> displayed = new CopyOnWriteArrayList<>();
    runner.onDisplay((workerId, event) -> displayed.add(event));

    SessionChatRunner.TurnResult first =
        runner.chat("first", null, "codex", temporaryDirectory.toString(), null, null);
    SessionChatRunner.TurnResult second =
        runner.chat("second", first.workerId(), null, temporaryDirectory.toString(), null, null);

    assertEquals("", first.assistantText());
    assertEquals("second reply", second.assistantText());
    assertEquals(List.of("first", "second"), session.sentPrompts());
    assertTrue(displayed.stream().anyMatch(event -> "tool.completed".equals(event.type())
        && "Error".equals(event.tool()) && "permanent failure".equals(event.text())));
  }

  private static final class PersistentCodexAgent implements SubAgent {
    private final CodexSubAgent parser = new CodexSubAgent("/none");
    private final PersistentSession session;

    private PersistentCodexAgent(PersistentSession session) {
      this.session = session;
    }

    @Override
    public String kind() {
      return "codex";
    }

    @Override
    public Optional<WorkerTypes.Discovered> discover() {
      return Optional.of(new WorkerTypes.Discovered("codex", Path.of("/bin/true")));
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
    public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest request) {
      throw new UnsupportedOperationException();
    }

    @Override
    public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest request) {
      throw new UnsupportedOperationException();
    }

    @Override
    public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest request) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean supportsPersistentSession() {
      return true;
    }

    @Override
    public PersistentSession createPersistentSession(WorkerTypes.PersistentSessionRequest request) {
      return session;
    }

    @Override
    public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
      return parser.parseLine(line);
    }

    @Override
    public String formatWorkerId(String nativeSessionId) {
      return parser.formatWorkerId(nativeSessionId);
    }

    @Override
    public Optional<String> parseNativeId(String workerId) {
      return parser.parseNativeId(workerId);
    }
  }

  private static final class ScriptedPersistentSession implements PersistentSession {
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private final List<String> sent = new ArrayList<>();

    @Override
    public void send(String prompt) {
      sent.add(prompt);
      if (sent.size() == 1) {
        lines.add("{\"method\":\"turn/failed\",\"params\":{\"threadId\":\"thread-error\",\"turnId\":\"turn-1\",\"turn\":{\"error\":{\"message\":\"permanent failure\"}}}}");
        lines.add("{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"thread-error\",\"turnId\":\"turn-1\"}}");
      } else {
        lines.add("{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-error\",\"turnId\":\"turn-2\",\"itemId\":\"message-2\",\"delta\":\"second reply\"}}");
        lines.add("{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"thread-error\",\"turnId\":\"turn-2\"}}");
      }
    }

    @Override
    public String nextLine() throws IOException {
      try {
        return lines.take();
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw new IOException(exception);
      }
    }

    @Override
    public boolean isAlive() {
      return true;
    }

    @Override
    public String nativeSessionId() {
      return "thread-error";
    }

    @Override
    public void interrupt() {}

    @Override
    public void close() {}

    private List<String> sentPrompts() {
      return List.copyOf(sent);
    }
  }
}
