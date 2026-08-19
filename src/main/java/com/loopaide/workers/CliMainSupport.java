package com.loopaide.workers;

import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class CliMainSupport {
  private static final Logger LOG = LoggerFactory.getLogger(CliMainSupport.class);

  private CliMainSupport() {}

  static String systemPrompt() {
    return systemPrompt(null);
  }

  static String systemPrompt(TurnRequest req) {
    try (InputStream in = CliMainSupport.class.getResourceAsStream("/prompts/main.txt")) {
      if (in == null) {
        throw new WorkerException("找不到主 agent 系统提示词");
      }
      String main = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      String extra = req == null || req.extraSystemPrompt() == null ? "" : req.extraSystemPrompt();
      if (extra.isBlank()) {
        return main;
      }
      return main + "\n\n" + extra;
    } catch (IOException e) {
      throw new WorkerException("读取主 agent 系统提示词失败", e);
    }
  }

  static String turn(TurnRequest req, SubAgent transport, StreamReader reader, Store store) {
    Path cwd =
        req.cwd() == null
            ? Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize()
            : req.cwd().toAbsolutePath().normalize();
    String prompt = agentPrompt(req);
    if (mustRespawnForCliMode(mainCliMode(store, req), req.cliMode())
        || mustRespawnForPrompt(store, req)) {
      clearMainWorker(store, req);
    }
    String existing = mainWorkerId(store, req);
    String requestId = UUID.randomUUID().toString();
    long startedAt = System.nanoTime();
    String sessionId =
        existing == null ? null : transport.parseNativeId(existing).orElse(null);
    String workerId = existing;
    Long pid = null;
    Integer exitCode = null;
    String output = "";
    String status = "error";
    SessionJournal journal = store == null ? null : new SessionJournal(store);
    if (journal != null) {
      journal.input(req.loopId(), SessionJournal.MAIN, requestId, req.mode(), sessionId, prompt);
    }
    String inputLine =
        AgentIoLog.input(
            requestId,
            req.loopId(),
            "main",
            transport.kind(),
            req.mode(),
            sessionId,
            workerId,
            cwd,
            prompt);
    LOG.info("{}", inputLine);
    if (store != null) {
      AgentIoArchive.append(store, req.loopId(), inputLine);
    }
    WorkerTypes.SpawnSpec spec;
    if (existing == null) {
      spec = transport.spawn(new WorkerTypes.SpawnRequest(prompt, cwd, req.cliMode(), req.model()));
    } else {
      String nativeId =
          transport
              .parseNativeId(existing)
              .orElseThrow(() -> new WorkerException("主 session id 无效：" + existing));
      spec =
          SessionRecovery.resumeOrReplay(
              transport,
              nativeId,
              prompt,
              cwd,
              journal,
              req.loopId(),
              SessionJournal.MAIN,
              req.taskSnapshotJson(),
              req.cliMode(),
              req.model());
    }
    ProcessBuilder pb = new ProcessBuilder(spec.argv());
    if (spec.cwd() != null) {
      pb.directory(spec.cwd().toFile());
    }
    pb.redirectErrorStream(true);
    Process process;
    try {
      process = pb.start();
      pid = process.pid();
      LiveMainTurns.attach(req.loopId(), pid);
      process.getOutputStream().close();
      if (journal != null) {
        journal.process(req.loopId(), SessionJournal.MAIN, requestId, req.mode(), sessionId, pid);
      }
    } catch (IOException e) {
      String failLine =
          AgentIoLog.output(
              requestId,
              req.loopId(),
              "main",
              transport.kind(),
              req.mode(),
              sessionId,
              workerId,
              cwd,
              pid,
              exitCode,
              status,
              elapsedMs(startedAt),
              e.getMessage());
      LOG.warn("{}", failLine);
      if (store != null) {
        AgentIoArchive.append(store, req.loopId(), failLine);
      }
      throw new WorkerException("拉起主 agent 失败", e);
    }
    try {
      List<WorkerTypes.StreamEvent> events;
      try {
        events = reader.consume(process.getInputStream(), transport, req.loopId(), "main");
      } catch (WorkerException e) {
        if (LiveMainTurns.signaled(req.loopId())) {
          status = "interrupted";
          throw new WorkerException("已中断", e);
        }
        throw e;
      }
      if (journal != null) {
        for (WorkerTypes.StreamEvent event : events) {
          journal.stream(req.loopId(), SessionJournal.MAIN, requestId, req.mode(), sessionId, event);
        }
      }
      int code;
      try {
        code = process.waitFor();
        exitCode = code;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        status = "interrupted";
        throw new WorkerException("已中断", e);
      }
      bindMainWorker(store, req, transport, events);
      output = lastText(events);
      sessionId = firstSessionId(events, sessionId);
      workerId = sessionId == null ? workerId : transport.formatWorkerId(sessionId);
      if (LiveMainTurns.signaled(req.loopId())) {
        status = "interrupted";
        throw new WorkerException("已中断");
      }
      boolean failed = events.stream().anyMatch(WorkerTypes.StreamEvent::terminalFailure);
      boolean success = events.stream().anyMatch(WorkerTypes.StreamEvent::terminalSuccess);
      if (failed || (!success && code != 0)) {
        status = "failure";
        throw new WorkerException("主 agent 本轮失败" + snippet(output));
      }
      status = "success";
      return output;
    } finally {
      if (pid != null) {
        LiveMainTurns.detach(req.loopId(), pid);
      }
      if (journal != null) {
        journal.terminal(
            req.loopId(), SessionJournal.MAIN, requestId, req.mode(), sessionId, exitCode, status);
      }
      String line =
          AgentIoLog.output(
              requestId,
              req.loopId(),
              "main",
              transport.kind(),
              req.mode(),
              sessionId,
              workerId,
              cwd,
              pid,
              exitCode,
              status,
              elapsedMs(startedAt),
              output);
      if ("success".equals(status)) {
        LOG.info("{}", line);
      } else {
        LOG.warn("{}", line);
      }
      if (store != null) {
        AgentIoArchive.append(store, req.loopId(), line);
      }
      process.destroy();
    }
  }

  static final String PROMPT_KIND = "coding";

  private static String agentPrompt(TurnRequest req) {
    String extra = req.extraSystemPrompt() == null ? "" : req.extraSystemPrompt();
    String user = userPrompt(req);
    return extra.isBlank() ? user : extra + "\n\n" + user;
  }

  private static String userPrompt(TurnRequest req) {
    String mode = req.mode() == null ? "" : req.mode();
    String goal = req.goal() == null ? "" : req.goal();
    String user = req.userMessage() == null ? "" : req.userMessage();
    String snapshot = req.taskSnapshotJson() == null ? "" : req.taskSnapshotJson();
    return switch (mode) {
      case "tick" -> "mode=tick\n目标：" + goal + "\n任务快照：\n" + snapshot;
      case "chat" -> "mode=chat\n" + user;
      default -> "mode=plan\n目标：" + goal + (user.isBlank() ? "" : "\n用户：" + user);
    };
  }

  static String normalizeCliMode(String mode) {
    if (mode == null || mode.isBlank()) {
      return "agent";
    }
    String trimmed = mode.trim().toLowerCase(Locale.ROOT);
    if ("ask".equals(trimmed) || "plan".equals(trimmed)) {
      return trimmed;
    }
    return "agent";
  }

  static boolean mustRespawnForCliMode(String previous, String next) {
    String requested = normalizeCliMode(next);
    if (previous == null || previous.isBlank()) {
      return "agent".equals(requested);
    }
    return !normalizeCliMode(previous).equals(requested);
  }

  static boolean mustRespawnForPrompt(String previous) {
    return previous == null || previous.isBlank() || !PROMPT_KIND.equals(previous);
  }

  private static boolean mustRespawnForPrompt(Store store, TurnRequest req) {
    if (store == null || req.loopId() == null || req.loopId().isBlank()) {
      return false;
    }
    return mustRespawnForPrompt(store.get(req.loopId()).map(Loop::getMainPromptKind).orElse(""));
  }

  private static String mainWorkerId(Store store, TurnRequest req) {
    if (store == null || req.loopId() == null || req.loopId().isBlank()) {
      return null;
    }
    return store
        .get(req.loopId())
        .map(Loop::getMainWorkerId)
        .filter(id -> id != null && !id.isBlank())
        .orElse(null);
  }

  private static String mainCliMode(Store store, TurnRequest req) {
    if (store == null || req.loopId() == null || req.loopId().isBlank()) {
      return "";
    }
    return store.get(req.loopId()).map(Loop::getMainCliMode).orElse("");
  }

  private static void clearMainWorker(Store store, TurnRequest req) {
    if (store == null || req.loopId() == null || req.loopId().isBlank()) {
      return;
    }
    store
        .get(req.loopId())
        .ifPresent(
            loop -> {
              loop.setMainWorkerId("");
              store.put(loop);
            });
  }

  private static void bindMainWorker(
      Store store, TurnRequest req, SubAgent transport, List<WorkerTypes.StreamEvent> events) {
    if (store == null || req.loopId() == null || req.loopId().isBlank()) {
      return;
    }
    String nativeId = null;
    for (WorkerTypes.StreamEvent event : events) {
      if (event.nativeSessionId() != null && !event.nativeSessionId().isBlank()) {
        nativeId = event.nativeSessionId();
        break;
      }
    }
    String workerId = nativeId == null ? null : transport.formatWorkerId(nativeId);
    String cliMode = normalizeCliMode(req.cliMode());
    store
        .get(req.loopId())
        .ifPresent(
            loop -> {
              loop.setMainCliMode(cliMode);
              loop.setMainPromptKind(PROMPT_KIND);
              if (workerId != null
                  && (loop.getMainWorkerId() == null || loop.getMainWorkerId().isBlank())) {
                loop.setMainWorkerId(workerId);
              }
              store.put(loop);
            });
  }

  private static String lastText(List<WorkerTypes.StreamEvent> events) {
    String text = "";
    for (WorkerTypes.StreamEvent event : events) {
      if (event.text() != null) {
        text = event.text();
      }
    }
    return text;
  }

  private static String firstSessionId(
      List<WorkerTypes.StreamEvent> events, String fallback) {
    for (WorkerTypes.StreamEvent event : events) {
      if (event.nativeSessionId() != null && !event.nativeSessionId().isBlank()) {
        return event.nativeSessionId();
      }
    }
    return fallback;
  }

  private static long elapsedMs(long startedAt) {
    return (System.nanoTime() - startedAt) / 1_000_000L;
  }

  private static String snippet(String text) {
    if (text == null || text.isBlank()) {
      return "（空输出）";
    }
    String oneLine = text.replace('\n', ' ').trim();
    if (oneLine.length() > 400) {
      oneLine = oneLine.substring(0, 400) + "…";
    }
    return "：" + oneLine;
  }
}
