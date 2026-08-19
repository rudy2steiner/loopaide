package com.loopaide.session;

import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Hidden ask-mode spawn to title a session. Does not create or resume a listed chat. */
@Component
public class LlmSessionNamer implements SessionNamer {
  static final String MODEL = "composer-2.5";
  static final String MODE = "ask";

  private final SessionStore sessions;
  private final SubAgentRegistry subs;

  public LlmSessionNamer(SessionStore sessions, SubAgentRegistry subs) {
    this.sessions = sessions;
    this.subs = subs;
  }

  @Override
  public void afterTurn(SessionRecord rec, String userText, String assistantText) {
    Thread t = new Thread(() -> name(rec, userText, assistantText), "session-title");
    t.setDaemon(true);
    t.start();
  }

  void name(SessionRecord rec, String userText, String assistantText) {
    if (rec == null || rec.kind() == null || rec.kind().isBlank()) {
      return;
    }
    if (!SessionTitle.canReplace(rec.title(), userText)) {
      return;
    }
    try {
      SubAgent agent = subs.get(rec.kind());
      Path cwd =
          Path.of(
              rec.cwd() == null || rec.cwd().isBlank()
                  ? SessionChatRunner.defaultCwd(null)
                  : rec.cwd());
      WorkerTypes.SpawnSpec spec =
          agent.spawn(
              new WorkerTypes.SpawnRequest(
                  SessionTitle.prompt(userText, assistantText), cwd, MODE, MODEL));
      String reply = run(spec, agent);
      sessions.applyGeneratedTitle(SessionStore.refOf(rec), userText, reply);
    } catch (RuntimeException ignored) {
      // keep placeholder
    }
  }

  private static String run(WorkerTypes.SpawnSpec spec, SubAgent agent) {
    if (spec == null || spec.argv() == null || spec.argv().isEmpty()) {
      return "";
    }
    ProcessBuilder pb = new ProcessBuilder(spec.argv());
    if (spec.cwd() != null) {
      pb.directory(spec.cwd().toFile());
    }
    pb.redirectErrorStream(true);
    Process process;
    try {
      process = pb.start();
      process.getOutputStream().close();
    } catch (IOException e) {
      return "";
    }
    String reply = "";
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        var parsed = agent.parseLine(line);
        if (parsed.isEmpty()) {
          continue;
        }
        WorkerTypes.StreamEvent event = parsed.get();
        if (event.text() != null
            && !event.text().isBlank()
            && event.type() != null
            && event.type().startsWith("result")) {
          reply = event.text();
        }
      }
      process.waitFor();
    } catch (IOException e) {
      process.destroyForcibly();
      return "";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
      return "";
    }
    return reply;
  }
}
