package com.loopaide.daemon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.orchestrator.LoopService;
import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import com.loopaide.store.Task;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Live PTYs keyed by workerId. Closing a WebSocket only drops that viewer.
 */
@Component
public class PtyHub extends AbstractWebSocketHandler implements AutoCloseable {
  private final Store store;
  private final SubAgentRegistry subs;
  private final ObjectMapper mapper;
  private final Map<String, LivePty> byWorkerId = new ConcurrentHashMap<>();
  private LoopService loops;
  private SessionStore sessions;

  public PtyHub(Store store, SubAgentRegistry subs, ObjectMapper mapper) {
    this.store = store;
    this.subs = subs;
    this.mapper = mapper;
  }

  @Autowired(required = false)
  public void setLoopService(LoopService loops) {
    this.loops = loops;
  }

  @Autowired(required = false)
  public void setSessionStore(SessionStore sessions) {
    this.sessions = sessions;
  }

  public boolean isLive(String workerId) {
    if (workerId == null || workerId.isBlank()) {
      return false;
    }
    LivePty live = byWorkerId.get(workerId);
    return live != null && live.process.isAlive();
  }

  public LivePty get(String workerId) {
    return byWorkerId.get(workerId);
  }

  public LivePty ensure(String workerId, Path cwd) {
    LivePty existing = byWorkerId.get(workerId);
    if (existing != null && existing.process.isAlive()) {
      return existing;
    }
    if (isShellWorker(workerId)) {
      return start(workerId, shellArgv(), cwd);
    }
    SubAgent agent = subAgentFor(workerId);
    String nativeId = agent.parseNativeId(workerId).orElse("");
    WorkerTypes.PtySpec spec = agent.attachPty(new WorkerTypes.AttachRequest(nativeId, cwd));
    if (spec == null || spec.argv() == null || spec.argv().isEmpty()) {
      throw new ApiException(400, "无法接手：agent 未返回启动命令");
    }
    Path dir = spec.cwd() != null ? spec.cwd() : cwd;
    return start(workerId, spec.argv(), dir);
  }

  LivePty start(String workerId, List<String> argv, Path cwd) {
    try {
      Map<String, String> env = new HashMap<>(System.getenv());
      env.put("TERM", "xterm-256color");
      env.put("COLORTERM", "truecolor");
      env.put("COLUMNS", "120");
      env.put("LINES", "32");
      PtyProcess process =
          new PtyProcessBuilder()
              .setCommand(argv.toArray(String[]::new))
              .setDirectory(cwd.toAbsolutePath().toString())
              .setEnvironment(env)
              .setRedirectErrorStream(true)
              .start();
      LivePty live = new LivePty(workerId, process);
      byWorkerId.put(workerId, live);
      try {
        process.setWinSize(new WinSize(120, 32));
      } catch (Exception ignored) {
      }
      Thread reader = new Thread(() -> drain(live), "pty-" + workerId);
      reader.setDaemon(true);
      reader.start();
      live.reader = reader;
      return live;
    } catch (IOException e) {
      throw new ApiException(500, "启动终端失败：" + e.getMessage());
    }
  }

  public void markHuman(String loopId, String taskId) {
    Loop loop =
        store
            .get(loopId)
            .orElseThrow(() -> new ApiException(404, "找不到 loop " + loopId));
    if (taskId == null) {
      loop.setMainControl("human");
    } else {
      task(loop, taskId).setControl("human");
    }
    store.put(loop);
  }

  public void markHarness(String loopId, String taskId) {
    Loop loop =
        store
            .get(loopId)
            .orElseThrow(() -> new ApiException(404, "找不到 loop " + loopId));
    if (taskId == null) {
      loop.setMainControl("harness");
    } else {
      task(loop, taskId).setControl("harness");
    }
    store.put(loop);
  }

  AttachTarget resolve(String loopId, String target, String taskId) {
    return resolve(loopId, target, taskId, null);
  }

  AttachTarget resolve(String loopId, String target, String taskId, String termId) {
    return resolve(loopId, target, taskId, termId, null);
  }

  AttachTarget resolve(String loopId, String target, String taskId, String termId, String dir) {
    return resolve(loopId, target, taskId, termId, dir, null);
  }

  AttachTarget resolve(String loopId, String target, String taskId, String termId, String dir, String cwdHint) {
    if ("shell".equals(target)) {
      return resolveShell(loopId, termId, dir, cwdHint);
    }
    Loop loop = requireLoop(loopId);
    if (taskId != null && !taskId.isBlank()) {
      Task t = task(loop, taskId);
      String workerId = t.getWorkerId();
      if (workerId == null || workerId.isBlank()) {
        if (loops == null) {
          throw new ApiException(503, "编排服务尚未接线，无法为任务创建 session");
        }
        loops.kick(loop.getId(), taskId);
        loop = requireLoop(loop.getId());
        t = task(loop, taskId);
        workerId = t.getWorkerId();
      }
      if (workerId == null || workerId.isBlank()) {
        throw new ApiException(400, "任务尚未绑定 worker，无法接手");
      }
      if ("running".equals(t.getStatus())
          && t.getPid() != null
          && ProcessHandle.of(t.getPid()).map(ProcessHandle::isAlive).orElse(false)
          && !isLive(workerId)) {
        throw new ApiException(409, "任务还在自动执行，结束后再接手。要插话请用「插入对话」。");
      }
      Path cwd = cwdOf(t);
      return new AttachTarget(loop.getId(), taskId, workerId, cwd);
    }
    if (target == null || target.isBlank() || "main".equals(target)) {
      String workerId = loop.getMainWorkerId();
      if (workerId == null || workerId.isBlank()) {
        throw new ApiException(400, "主 session 尚不存在，请先 plan");
      }
      Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
      for (Task t : loop.getTasks()) {
        if (t.getCwd() != null && !t.getCwd().isBlank()) {
          cwd = Path.of(t.getCwd()).toAbsolutePath();
          break;
        }
      }
      return new AttachTarget(loop.getId(), null, workerId, cwd);
    }
    throw new ApiException(400, "请提供 target=main 或 taskId");
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) throws Exception {
    Map<String, String> q = query(session.getUri());
    try {
      AttachTarget at =
          resolve(q.get("loopId"), q.get("target"), q.get("taskId"), q.get("termId"), q.get("dir"), q.get("cwd"));
      LivePty live = ensure(at.workerId(), at.cwd());
      live.viewers.add(session);
      session.getAttributes().put("workerId", at.workerId());
      session.getAttributes().put("loopId", at.loopId());
      if (at.taskId() != null) {
        session.getAttributes().put("taskId", at.taskId());
      }
      if (!isShellWorker(at.workerId())) {
        markHuman(at.loopId(), at.taskId());
      }
    } catch (ApiException e) {
      if (session.isOpen()) {
        session.sendMessage(new TextMessage("{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}"));
        session.close(CloseStatus.NOT_ACCEPTABLE);
      }
    }
  }

  @Override
  protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
    LivePty live = liveFor(session);
    if (live == null) {
      return;
    }
    String payload = message.getPayload();
    if (payload != null && payload.startsWith("{") && payload.contains("resize")) {
      try {
        JsonNode n = mapper.readTree(payload);
        if ("resize".equals(n.path("type").asText())) {
          live.process.setWinSize(new WinSize(n.path("cols").asInt(80), n.path("rows").asInt(24)));
          return;
        }
      } catch (Exception ignored) {
      }
    }
    write(live, payload.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
    LivePty live = liveFor(session);
    if (live == null) {
      return;
    }
    byte[] bytes = new byte[message.getPayload().remaining()];
    message.getPayload().get(bytes);
    write(live, bytes);
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
    Object id = session.getAttributes().get("workerId");
    if (id instanceof String workerId) {
      LivePty live = byWorkerId.get(workerId);
      if (live != null) {
        live.viewers.remove(session);
        if (live.viewers.isEmpty()) {
          if (isShellWorker(workerId)) {
            live.process.destroyForcibly();
            byWorkerId.remove(workerId, live);
          } else {
            Object loopId = session.getAttributes().get("loopId");
            Object taskId = session.getAttributes().get("taskId");
            if (loopId instanceof String lid && !lid.isBlank()) {
              try {
                markHarness(lid, taskId instanceof String tid && !tid.isBlank() ? tid : null);
              } catch (RuntimeException ignored) {
              }
            }
          }
        }
      }
    }
  }

  @Override
  public void close() {
    for (LivePty live : byWorkerId.values()) {
      live.process.destroyForcibly();
    }
    byWorkerId.clear();
  }

  private LivePty liveFor(WebSocketSession session) {
    Object id = session.getAttributes().get("workerId");
    return id instanceof String workerId ? byWorkerId.get(workerId) : null;
  }

  private void write(LivePty live, byte[] bytes) {
    try {
      OutputStream out = live.process.getOutputStream();
      synchronized (out) {
        out.write(bytes);
        out.flush();
      }
    } catch (IOException ignored) {
    }
  }

  private void drain(LivePty live) {
    byte[] buf = new byte[8192];
    try (InputStream in = live.process.getInputStream()) {
      int n;
      while ((n = in.read(buf)) >= 0) {
        if (n == 0) {
          continue;
        }
        byte[] chunk = new byte[n];
        System.arraycopy(buf, 0, chunk, 0, n);
        for (WebSocketSession s : live.viewers) {
          if (!s.isOpen()) {
            continue;
          }
          try {
            synchronized (s) {
              s.sendMessage(new BinaryMessage(chunk));
            }
          } catch (IOException ignored) {
          }
        }
      }
    } catch (IOException ignored) {
    }
  }

  private SubAgent subAgentFor(String workerId) {
    String kind = workerId.contains(":") ? workerId.substring(0, workerId.indexOf(':')) : workerId;
    Optional<SubAgent> agent = subs.find(kind);
    if (agent.isEmpty()) {
      throw new ApiException(503, "无法接手：未找到 " + kind + " adapter");
    }
    return agent.get();
  }

  private AttachTarget resolveShell(String loopId, String termId, String dir, String cwdHint) {
    String key = loopId;
    Path cwd = null;
    Optional<Loop> loop = findLoop(loopId);
    if (loop.isPresent()) {
      key = loop.get().getId();
      cwd = cwdOf(loop.get());
    } else if (sessions != null && loopId != null && !loopId.isBlank()) {
      Optional<SessionRecord> rec = sessions.findRecord(loopId);
      if (rec.isPresent()) {
        key = rec.get().workerId() == null || rec.get().workerId().isBlank() ? loopId : rec.get().workerId();
        if (rec.get().cwd() != null && !rec.get().cwd().isBlank()) {
          cwd = Path.of(rec.get().cwd()).toAbsolutePath().normalize();
        }
      }
    }
    if (cwd == null && cwdHint != null && !cwdHint.isBlank()) {
      Path hinted = Path.of(cwdHint).toAbsolutePath().normalize();
      if (java.nio.file.Files.isDirectory(hinted)) {
        cwd = hinted;
      }
    }
    if (cwd == null && loopId != null && !loopId.isBlank() && !loopId.contains(":")) {
      Path asDir = Path.of(loopId).toAbsolutePath().normalize();
      if (java.nio.file.Files.isDirectory(asDir)) {
        cwd = asDir;
        key = loopId;
      }
    }
    if (cwd == null) {
      cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    }
    if (key == null || key.isBlank()) {
      key = "chat";
    }
    if (dir != null && !dir.isBlank()) {
      Path next = WorkspaceBrowse.resolve(cwd, dir);
      if (!java.nio.file.Files.isDirectory(next)) {
        throw new ApiException(400, "不是目录: " + dir);
      }
      cwd = next;
    }
    return new AttachTarget(key, null, shellWorkerId(key, termId), cwd);
  }

  private Optional<Loop> findLoop(String loopId) {
    if (loopId != null && !loopId.isBlank()) {
      Optional<Loop> found = store.get(loopId);
      if (found.isPresent()) {
        return found;
      }
      return Optional.empty();
    }
    return store.currentId().flatMap(store::get);
  }

  private Loop requireLoop(String loopId) {
    String id = loopId;
    if (id == null || id.isBlank()) {
      id = store.currentId().orElseThrow(() -> new ApiException(400, "没有活动 loop"));
    }
    final String resolved = id;
    return store.get(resolved).orElseThrow(() -> new ApiException(404, "找不到 loop " + resolved));
  }

  private static Task task(Loop loop, String taskId) {
    return loop.getTasks().stream()
        .filter(t -> taskId.equals(t.getId()))
        .findFirst()
        .orElseThrow(() -> new ApiException(404, "找不到任务 " + taskId));
  }

  static boolean isShellWorker(String workerId) {
    return workerId != null && workerId.startsWith("shell:");
  }

  static String shellWorkerId(String loopId, String termId) {
    String term = termId == null ? "" : termId.replaceAll("[^A-Za-z0-9_-]", "");
    if (term.isBlank()) {
      term = "1";
    }
    return "shell:" + loopId + ":" + term;
  }

  static List<String> shellArgv() {
    String shell = System.getenv("SHELL");
    if (shell == null || shell.isBlank()) {
      shell = "/bin/zsh";
    }
    return List.of(shell, "-l");
  }

  static Path cwdOf(Loop loop) {
    if (loop.getWorkspace() != null && !loop.getWorkspace().isBlank()) {
      return Path.of(loop.getWorkspace()).toAbsolutePath().normalize();
    }
    if (loop.getTasks() != null) {
      for (Task t : loop.getTasks()) {
        if (t.getCwd() != null && !t.getCwd().isBlank()) {
          return cwdOf(t);
        }
      }
    }
    return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
  }

  static Path cwdOf(Task task) {
    if (task.getCwd() != null && !task.getCwd().isBlank()) {
      return Path.of(task.getCwd()).toAbsolutePath().normalize();
    }
    return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
  }

  static Map<String, String> query(URI uri) {
    Map<String, String> m = new HashMap<>();
    if (uri == null || uri.getRawQuery() == null) {
      return m;
    }
    for (String p : uri.getRawQuery().split("&")) {
      int i = p.indexOf('=');
      String k = URLDecoder.decode(i < 0 ? p : p.substring(0, i), StandardCharsets.UTF_8);
      String v = i < 0 ? "" : URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8);
      m.put(k, v);
    }
    return m;
  }

  static final class LivePty {
    final String workerId;
    final PtyProcess process;
    final List<WebSocketSession> viewers = new CopyOnWriteArrayList<>();
    Thread reader;

    LivePty(String workerId, PtyProcess process) {
      this.workerId = workerId;
      this.process = process;
    }
  }

  record AttachTarget(String loopId, String taskId, String workerId, Path cwd) {}
}
