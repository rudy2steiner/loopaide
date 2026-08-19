package com.loopaide.session;

import com.loopaide.workers.AssistantStream;
import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.ChatDisplayParser;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Print-mode Chat for an agent session. Spawn/resume/parse go through {@link SubAgentRegistry}
 * only; events persist to {@link SessionStore}, not loop {@code chat.jsonl}.
 */
@Component
public class SessionChatRunner {
  public record TurnResult(String workerId, String assistantText, String assistantId) {
    public TurnResult(String workerId, String assistantText) {
      this(workerId, assistantText, "");
    }

    public TurnResult {
      workerId = workerId == null ? "" : workerId;
      assistantText = assistantText == null ? "" : assistantText;
      assistantId = assistantId == null ? "" : assistantId;
    }
  }

  @FunctionalInterface
  public interface DisplayListener {
    void onDisplay(String workerId, ChatDisplayEvent event);
  }

  private final SessionStore sessions;
  private final SubAgentRegistry subs;
  private final SessionNamer namer;
  private final ConcurrentHashMap<String, LiveTurn> live = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Composer> composers = new ConcurrentHashMap<>();
  private final CopyOnWriteArrayList<DisplayListener> displayListeners = new CopyOnWriteArrayList<>();

  public SessionChatRunner(SessionStore sessions, SubAgentRegistry subs) {
    this(sessions, subs, SessionNamer.noop());
  }

  @Autowired
  public SessionChatRunner(SessionStore sessions, SubAgentRegistry subs, SessionNamer namer) {
    this.sessions = sessions;
    this.subs = subs;
    this.namer = namer == null ? SessionNamer.noop() : namer;
  }

  public AutoCloseable onDisplay(DisplayListener listener) {
    if (listener == null) {
      return () -> {};
    }
    displayListeners.add(listener);
    return () -> displayListeners.remove(listener);
  }

  public SessionRecord create(String kind, String cwd, String mode, String model) {
    SubAgent agent = subs.get(kind);
    String dir = cwd == null || cwd.isBlank() ? "" : defaultCwd(cwd);
    SessionRecord rec = sessions.create(agent.kind(), dir);
    if ((mode != null && !mode.isBlank()) || (model != null && !model.isBlank())) {
      composers.put(SessionStore.refOf(rec), new Composer(blankToNull(mode), blankToNull(model)));
    }
    return rec;
  }

  public TurnResult chat(
      String message, String workerId, String kind, String cwd, String mode, String model) {
    return chat(message, workerId, kind, cwd, mode, model, null);
  }

  public TurnResult chat(
      String message,
      String workerId,
      String kind,
      String cwd,
      String mode,
      String model,
      Consumer<ChatDisplayEvent> liveEvents) {
    return chat(message, workerId, kind, cwd, mode, model, liveEvents, null);
  }

  public TurnResult chat(
      String message,
      String workerId,
      String kind,
      String cwd,
      String mode,
      String model,
      Consumer<ChatDisplayEvent> liveEvents,
      String messageId) {
    if (message == null || message.isBlank()) {
      throw new IllegalArgumentException("请提供消息");
    }
    SessionRecord rec = resolve(workerId, kind, cwd, message);
    String ref = SessionStore.refOf(rec);
    Composer composer = composerOf(ref, rec, mode, model);
    Map<String, Object> user = sessions.appendUser(ref, message, messageId);
    emit(
        ref,
        new ChatDisplayEvent("user", null, null, null, null, message).withId(stringId(user.get("id"))),
        liveEvents);
    SubAgent agent = subs.get(rec.kind());
    stopLive(rec);
    WorkerTypes.SpawnSpec spec = specOf(agent, rec, message, composer);
    Process process = start(spec);
    LiveTurn turn = new LiveTurn(process, rec);
    register(turn);
    try {
      String assistant = consume(process, agent, turn, liveEvents);
      try {
        process.waitFor();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        process.destroyForcibly();
      }
      maybeName(turn.rec, message, assistant);
      return new TurnResult(turn.workerId(), assistant, turn.assistantId());
    } finally {
      unregister(turn);
    }
  }

  public void stop(String workerId) {
    if (workerId == null || workerId.isBlank()) {
      throw new IllegalArgumentException("请提供 workerId");
    }
    LiveTurn turn = findLive(workerId);
    if (turn != null) {
      turn.process.destroyForcibly();
      return;
    }
    SessionRecord rec = sessions.find(workerId);
    if (rec != null) {
      stopLive(rec);
    }
  }

  public boolean sameSession(String a, String b) {
    if (a == null || b == null || a.isBlank() || b.isBlank()) {
      return false;
    }
    if (a.equals(b)) {
      return true;
    }
    LiveTurn left = findLive(a);
    LiveTurn right = findLive(b);
    if (left != null && left == right) {
      return true;
    }
    if (left != null && left.aliases.contains(b)) {
      return true;
    }
    if (right != null && right.aliases.contains(a)) {
      return true;
    }
    SessionRecord ra = sessions.find(a);
    SessionRecord rb = sessions.find(b);
    if (ra == null || rb == null) {
      return false;
    }
    if (ra.pending() != null && ra.pending().equals(rb.pending())) {
      return true;
    }
    return ra.workerId() != null && !ra.workerId().isBlank() && ra.workerId().equals(rb.workerId());
  }

  private void maybeName(SessionRecord rec, String userText, String assistantText) {
    if (rec == null) {
      return;
    }
    SessionSnapshot snap = sessions.get(SessionStore.refOf(rec));
    long users =
        snap.events().stream()
            .filter(event -> "user".equals(String.valueOf(event.getOrDefault("role", ""))))
            .count();
    if (users != 1) {
      return;
    }
    SessionRecord latest = sessions.find(SessionStore.refOf(rec));
    namer.afterTurn(latest == null ? rec : latest, userText, assistantText);
  }

  public static String defaultCwd(String cwd) {
    if (cwd == null || cwd.isBlank()) {
      return Path.of(System.getProperty("user.home")).toAbsolutePath().normalize().toString();
    }
    return Path.of(cwd).toAbsolutePath().normalize().toString();
  }

  private SessionRecord resolve(String workerId, String kind, String cwd, String message) {
    if (workerId != null && !workerId.isBlank()) {
      SessionRecord rec = sessions.find(workerId);
      if (rec == null) {
        throw new IllegalArgumentException("找不到 session " + workerId);
      }
      return rec;
    }
    if (kind == null || kind.isBlank()) {
      throw new IllegalArgumentException("请提供 kind");
    }
    return create(kind, cwd, null, null);
  }

  private Composer composerOf(String ref, SessionRecord rec, String mode, String model) {
    if ((mode != null && !mode.isBlank()) || (model != null && !model.isBlank())) {
      Composer next = new Composer(blankToNull(mode), blankToNull(model));
      composers.put(ref, next);
      if (rec.workerId() != null && !rec.workerId().isBlank()) {
        composers.put(rec.workerId(), next);
      }
      return next;
    }
    Composer stored = composers.get(ref);
    if (stored != null) {
      return stored;
    }
    if (rec.workerId() != null && !rec.workerId().isBlank()) {
      return composers.getOrDefault(rec.workerId(), Composer.EMPTY);
    }
    return Composer.EMPTY;
  }

  private WorkerTypes.SpawnSpec specOf(SubAgent agent, SessionRecord rec, String message, Composer composer) {
    Path dir = Path.of(rec.cwd() == null || rec.cwd().isBlank() ? defaultCwd(null) : rec.cwd());
    String nativeId = nativeId(rec);
    if (nativeId != null && !nativeId.isBlank()) {
      return agent.resume(
          new WorkerTypes.ResumeRequest(nativeId, message, dir, composer.mode, composer.model));
    }
    return agent.spawn(new WorkerTypes.SpawnRequest(message, dir, composer.mode, composer.model));
  }

  private Process start(WorkerTypes.SpawnSpec spec) {
    if (spec == null || spec.argv() == null || spec.argv().isEmpty()) {
      throw new IllegalArgumentException("会话启动参数为空");
    }
    ProcessBuilder pb = new ProcessBuilder(spec.argv());
    if (spec.cwd() != null) {
      pb.directory(spec.cwd().toFile());
    }
    pb.redirectErrorStream(true);
    try {
      Process process = pb.start();
      process.getOutputStream().close();
      return process;
    } catch (IOException e) {
      throw new IllegalArgumentException("拉起会话失败", e);
    }
  }

  private String consume(
      Process process, SubAgent agent, LiveTurn turn, Consumer<ChatDisplayEvent> liveEvents) {
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        String ref = turn.ref();
        sessions.appendNdjson(ref, line);
        agent.parseLine(line).ifPresent(event -> onParsed(turn, event));
        ChatDisplayParser.parse(line).ifPresent(event -> onDisplay(turn, event, liveEvents));
      }
    } catch (IOException e) {
      throw new IllegalArgumentException("读取会话输出失败", e);
    }
    String text = turn.assistant.text();
    if (!text.isBlank()) {
      String id = turn.ensureAssistantId();
      sessions.appendAssistant(turn.ref(), text, id);
      emit(
          turn.workerId(),
          new ChatDisplayEvent("assistant", null, null, null, null, text).withId(id),
          liveEvents);
    }
    return text;
  }

  private void onParsed(LiveTurn turn, WorkerTypes.StreamEvent event) {
    if (event.nativeSessionId() != null && !event.nativeSessionId().isBlank() && turn.pending() != null) {
      SessionRecord bound = sessions.bind(turn.pending(), event.nativeSessionId());
      turn.bind(bound);
      rekey(turn);
    }
    if (event.text() != null
        && !event.text().isBlank()
        && event.type() != null
        && event.type().startsWith("result")
        && turn.assistant.text().isBlank()) {
      turn.assistant.onComplete(event.text());
    }
  }

  private void onDisplay(LiveTurn turn, ChatDisplayEvent event, Consumer<ChatDisplayEvent> liveEvents) {
    if (event == null) {
      return;
    }
    if ("retry".equals(event.type())) {
      turn.assistant.onRetry();
      return;
    }
    ChatDisplayEvent persisted = persistDisplay(turn, event);
    if (persisted == null) {
      return;
    }
    emit(turn.workerId(), persisted, liveEvents);
  }

  private ChatDisplayEvent persistDisplay(LiveTurn turn, ChatDisplayEvent event) {
    if ("assistant".equals(event.type())) {
      if (event.complete()) {
        turn.assistant.onComplete(event.text());
        return null;
      }
      return turn.assistant
          .onDelta(event.text() == null ? "" : event.text())
          .map(delta -> event.withText(delta).withId(turn.ensureAssistantId()))
          .orElse(null);
    }
    if (event.type() == null || !event.type().startsWith("tool")) {
      return event;
    }
    turn.assistant.onTool();
    String ref = turn.ref();
    if (isAsk(event)) {
      Map<String, Object> row;
      if (event.skippedAsk()) {
        row = sessions.appendAskSkip(ref, event.callId());
      } else if (event.type().contains("started") || event.type().contains("tool.started")) {
        row = sessions.appendAsk(ref, event.callId(), event.text(), questions(event));
      } else {
        return event;
      }
      return event.withId(stringId(row.get("id")));
    }
    Map<String, Object> row = new java.util.LinkedHashMap<>(event.toCard());
    row.put("role", "tool");
    Map<String, Object> persisted = sessions.append(ref, row);
    return event.withId(stringId(persisted.get("id")));
  }

  private void emit(String workerId, ChatDisplayEvent event, Consumer<ChatDisplayEvent> liveEvents) {
    if (liveEvents != null) {
      liveEvents.accept(event);
    }
    for (DisplayListener listener : displayListeners) {
      try {
        listener.onDisplay(workerId, event);
      } catch (RuntimeException ignored) {
      }
    }
  }

  private void stopLive(SessionRecord rec) {
    LiveTurn turn = findLive(SessionStore.refOf(rec));
    if (turn == null && rec.workerId() != null) {
      turn = findLive(rec.workerId());
    }
    if (turn == null && rec.pending() != null) {
      turn = findLive(rec.pending());
    }
    if (turn != null && turn.process.isAlive()) {
      turn.process.destroyForcibly();
      try {
        turn.process.waitFor();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void register(LiveTurn turn) {
    for (String alias : turn.aliases) {
      if (alias != null && !alias.isBlank()) {
        live.put(alias, turn);
      }
    }
  }

  private void unregister(LiveTurn turn) {
    live.values().removeIf(item -> item == turn);
  }

  private void rekey(LiveTurn turn) {
    register(turn);
  }

  private LiveTurn findLive(String ref) {
    if (ref == null || ref.isBlank()) {
      return null;
    }
    LiveTurn turn = live.get(ref);
    if (turn != null) {
      return turn;
    }
    for (LiveTurn item : live.values()) {
      if (item.aliases.contains(ref)) {
        return item;
      }
    }
    return null;
  }

  private static String nativeId(SessionRecord rec) {
    if (rec.pending() != null && !rec.pending().isBlank()) {
      return "";
    }
    String workerId = rec.workerId();
    if (workerId == null || workerId.isBlank()) {
      return "";
    }
    int colon = workerId.indexOf(':');
    if (colon > 0 && colon < workerId.length() - 1) {
      return workerId.substring(colon + 1);
    }
    return workerId;
  }

  private static boolean isAsk(ChatDisplayEvent event) {
    String tool = event.tool();
    return tool != null && tool.toLowerCase().contains("askquestion");
  }

  private static List<?> questions(ChatDisplayEvent event) {
    Map<String, Object> extra = event.extra();
    if (extra == null) {
      return List.of();
    }
    Object q = extra.get("questions");
    return q instanceof List<?> list ? list : List.of();
  }

  private static String stringId(Object id) {
    return id == null ? "" : id.toString();
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private record Composer(String mode, String model) {
    static final Composer EMPTY = new Composer(null, null);
  }

  private static final class LiveTurn {
    private final Process process;
    private final Set<String> aliases = ConcurrentHashMap.newKeySet();
    private final AssistantStream assistant = new AssistantStream();
    private volatile SessionRecord rec;
    private volatile String assistantId;

    LiveTurn(Process process, SessionRecord rec) {
      this.process = process;
      this.rec = rec;
      addAlias(SessionStore.refOf(rec));
      addAlias(rec.pending());
      addAlias(rec.workerId());
    }

    String ensureAssistantId() {
      String id = assistantId;
      if (id == null || id.isBlank()) {
        id = UUID.randomUUID().toString();
        assistantId = id;
      }
      return id;
    }

    String assistantId() {
      return assistantId == null ? "" : assistantId;
    }

    void bind(SessionRecord bound) {
      this.rec = bound;
      addAlias(bound.workerId());
      int colon = bound.workerId() == null ? -1 : bound.workerId().indexOf(':');
      if (colon > 0) {
        addAlias(bound.workerId().substring(colon + 1));
      }
    }

    String ref() {
      return SessionStore.refOf(rec);
    }

    String workerId() {
      if (rec.workerId() != null && !rec.workerId().isBlank()) {
        return rec.workerId();
      }
      return SessionStore.refOf(rec);
    }

    String pending() {
      return rec.pending();
    }

    private void addAlias(String alias) {
      if (alias != null && !alias.isBlank()) {
        aliases.add(alias);
      }
    }
  }
}
