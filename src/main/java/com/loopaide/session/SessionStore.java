package com.loopaide.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.loopaide.store.FileStore;
import com.loopaide.store.Store;
import com.loopaide.store.StoreException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class SessionStore {
  private static final String PENDING_PREFIX = "_pending-";
  private final Path home;
  private final ObjectMapper events;
  private final ObjectMapper indexMapper;
  private final ReentrantLock mutex = new ReentrantLock();
  private boolean legacyAliasesMigrated;

  @Autowired
  public SessionStore(Store store) {
    this(homeOf(store));
  }

  public SessionStore(Path home) {
    this.home = home.toAbsolutePath().normalize();
    this.events = new ObjectMapper();
    this.indexMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
  }

  public SessionRecord create(String kind, String cwd) {
    return create(kind, cwd, null);
  }

  public SessionRecord create(String kind, String cwd, String title) {
    if (kind == null || kind.isBlank()) {
      throw new StoreException("kind 不能为空");
    }
    mutex.lock();
    try {
      String localId = UUID.randomUUID().toString();
      String now = Instant.now().toString();
      SessionRecord rec =
          new SessionRecord("", kind, cwd == null ? "" : cwd, now, now, localId, blankToNull(title));
      List<SessionRecord> all = readIndex();
      all.add(rec);
      writeIndex(all);
      return rec;
    } catch (IOException e) {
      throw new StoreException("写入 session index 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public SessionRecord bind(String localId, String nativeSessionId) {
    if (unsafe(localId) || unsafe(nativeSessionId)) {
      throw new StoreException("非法 session id");
    }
    mutex.lock();
    try {
      List<SessionRecord> all = readIndex();
      int at = indexOfPending(all, localId);
      if (at < 0) {
        throw new StoreException("找不到 pending session " + localId);
      }
      SessionRecord rec = all.get(at);
      Path dest = jsonl(nativeSessionId);
      Path src = pendingJsonl(localId);
      renameTranscript(src, dest);
      renameTranscript(pendingNdjson(localId), ndjson(nativeSessionId));
      String now = Instant.now().toString();
      SessionRecord bound =
          new SessionRecord(
              rec.kind() + ":" + nativeSessionId,
              rec.kind(),
              rec.cwd(),
              rec.createdAt(),
              now,
              localId,
              rec.title());
      all.set(at, bound);
      writeIndex(all);
      return bound;
    } catch (IOException e) {
      throw new StoreException("绑定 session 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public Map<String, Object> appendUser(String sessionRef, String text) {
    return appendUser(sessionRef, text, null);
  }

  public Map<String, Object> appendUser(String sessionRef, String text, String id) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("role", "user");
    row.put("text", text == null ? "" : text);
    if (id != null && !id.isBlank()) {
      row.put("id", id);
    }
    Map<String, Object> persisted = append(sessionRef, row);
    maybePlaceholder(sessionRef, text);
    return persisted;
  }

  public Map<String, Object> appendAssistant(String sessionRef, String text) {
    return appendAssistant(sessionRef, text, null);
  }

  public Map<String, Object> appendAssistant(String sessionRef, String text, String id) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("role", "assistant");
    row.put("text", text == null ? "" : text);
    if (id != null && !id.isBlank()) {
      row.put("id", id);
    }
    return append(sessionRef, row);
  }

  public Map<String, Object> appendAsk(
      String sessionRef, String callId, String text, List<?> questions) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("role", "tool");
    row.put("tool", "askQuestion");
    if (callId != null && !callId.isBlank()) {
      row.put("callId", callId);
    }
    if (text != null && !text.isBlank()) {
      row.put("text", text);
    }
    if (questions != null && !questions.isEmpty()) {
      row.put("questions", questions);
    }
    String waiting = waitingActivity(text, questions);
    if (!waiting.isBlank()) {
      row.put("activity", waiting);
    }
    return append(sessionRef, row);
  }

  public Map<String, Object> appendAskSkip(String sessionRef, String callId) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("role", "tool");
    row.put("tool", "askQuestion");
    row.put("type", "tool.completed");
    if (callId != null && !callId.isBlank()) {
      row.put("callId", callId);
    }
    row.put("skipped", true);
    return append(sessionRef, row);
  }

  public Map<String, Object> append(String sessionRef, Map<String, Object> event) {
    mutex.lock();
    try {
      SessionRecord rec = require(sessionRef);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", usableEventId(event));
      row.put("at", Instant.now().toString());
      row.put("sessionId", eventSessionId(rec));
      if (event != null) {
        for (var entry : event.entrySet()) {
          if (entry.getKey() == null || "id".equals(entry.getKey()) || entry.getValue() == null) {
            continue;
          }
          if (!row.containsKey(entry.getKey())) {
            row.put(entry.getKey(), entry.getValue());
          }
        }
      }
      if (!row.containsKey("role")) {
        throw new StoreException("session 事件缺少 role");
      }
      appendLine(jsonlFor(rec), events.writeValueAsString(row));
      touch(rec);
      return row;
    } catch (IOException e) {
      throw new StoreException("追加 session 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public void appendNdjson(String sessionRef, String line) {
    mutex.lock();
    try {
      SessionRecord rec = require(sessionRef);
      appendLine(ndjsonFor(rec), line);
    } finally {
      mutex.unlock();
    }
  }

  public Optional<SessionRecord> findRecord(String ref) {
    mutex.lock();
    try {
      return Optional.ofNullable(lookup(ref));
    } finally {
      mutex.unlock();
    }
  }

  public SessionSnapshot get(String workerIdOrSessionId) {
    mutex.lock();
    try {
      SessionRecord rec = lookup(workerIdOrSessionId);
      Path file = rec != null ? jsonlFor(rec) : jsonlGuess(workerIdOrSessionId);
      if (file == null || !Files.exists(file)) {
        return new SessionSnapshot(rec == null ? "" : rec.workerId(), List.of(), "");
      }
      List<Map<String, Object>> raw = readJsonl(file);
      List<Map<String, Object>> merged = mergeAsks(raw);
      String workerId = rec == null ? nullToEmpty(workerIdOrSessionId) : nullToEmpty(rec.workerId());
      return new SessionSnapshot(workerId, merged, activity(merged));
    } finally {
      mutex.unlock();
    }
  }

  public List<SessionRecord> list() {
    mutex.lock();
    try {
      return List.copyOf(readIndex());
    } catch (IOException e) {
      throw new StoreException("读取 session index 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public List<SessionListItem> listWithActivity() {
    List<SessionListItem> out = new ArrayList<>();
    for (SessionRecord rec : list()) {
      String ref = refOf(rec);
      SessionSnapshot snap = get(ref);
      String workerId =
          rec.workerId() == null || rec.workerId().isBlank()
              ? nullToEmpty(rec.pending())
              : rec.workerId();
      out.add(
          new SessionListItem(
              workerId,
              rec.kind(),
              rec.cwd(),
              rec.createdAt(),
              rec.lastAt(),
              snap.activity(),
              rec.title() == null ? "" : rec.title(),
              rec.pending()));
    }
    return out;
  }

  public SessionRecord applyGeneratedTitle(String ref, String userText, String title) {
    String cleaned = SessionTitle.clean(title);
    if (cleaned.isBlank()) {
      return find(ref);
    }
    mutex.lock();
    try {
      List<SessionRecord> all = readIndex();
      int at = indexOfRef(all, ref);
      if (at < 0) {
        throw new StoreException("找不到 session " + ref);
      }
      SessionRecord rec = all.get(at);
      if (!SessionTitle.canReplace(rec.title(), userText)) {
        return rec;
      }
      SessionRecord updated =
          new SessionRecord(
              rec.workerId(), rec.kind(), rec.cwd(), rec.createdAt(), rec.lastAt(), rec.pending(), cleaned);
      all.set(at, updated);
      writeIndex(all);
      return updated;
    } catch (IOException e) {
      throw new StoreException("写入 session index 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public SessionRecord rename(String ref, String title) {
    String next = title == null ? "" : title.trim();
    if (next.isBlank()) {
      throw new StoreException("请提供 title");
    }
    if (next.length() > 60) {
      next = next.substring(0, 60);
    }
    mutex.lock();
    try {
      List<SessionRecord> all = readIndex();
      int at = indexOfRef(all, ref);
      if (at < 0) {
        throw new StoreException("找不到 session " + ref);
      }
      SessionRecord rec = all.get(at);
      SessionRecord updated =
          new SessionRecord(
              rec.workerId(), rec.kind(), rec.cwd(), rec.createdAt(), rec.lastAt(), rec.pending(), next);
      all.set(at, updated);
      writeIndex(all);
      return updated;
    } catch (IOException e) {
      throw new StoreException("写入 session index 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public SessionRecord setCwd(String ref, String cwd) {
    String next = cwd == null ? "" : cwd.trim();
    if (next.isBlank()) {
      throw new StoreException("请选择工作区");
    }
    String dir = Path.of(next).toAbsolutePath().normalize().toString();
    mutex.lock();
    try {
      List<SessionRecord> all = readIndex();
      int at = indexOfRef(all, ref);
      if (at < 0) {
        throw new StoreException("找不到 session " + ref);
      }
      SessionRecord rec = all.get(at);
      SessionRecord updated =
          new SessionRecord(
              rec.workerId(), rec.kind(), dir, rec.createdAt(), rec.lastAt(), rec.pending(), rec.title());
      all.set(at, updated);
      writeIndex(all);
      return updated;
    } catch (IOException e) {
      throw new StoreException("写入 session index 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public SessionRecord delete(String ref) {
    mutex.lock();
    try {
      List<SessionRecord> all = readIndex();
      int at = indexOfRef(all, ref);
      if (at < 0) {
        throw new StoreException("找不到 session " + ref);
      }
      SessionRecord rec = all.remove(at);
      writeIndex(all);
      deleteQuietly(jsonlFor(rec));
      deleteQuietly(ndjsonFor(rec));
      return rec;
    } catch (IOException e) {
      throw new StoreException("删除 session 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public SessionRecord find(String workerIdOrSessionId) {
    mutex.lock();
    try {
      return lookup(workerIdOrSessionId);
    } finally {
      mutex.unlock();
    }
  }

  private void maybePlaceholder(String sessionRef, String text) {
    SessionRecord rec = find(sessionRef);
    if (rec == null || (rec.title() != null && !rec.title().isBlank())) {
      return;
    }
    String title = SessionTitle.placeholder(text);
    if (title.isBlank()) {
      return;
    }
    rename(sessionRef, title);
  }

  private void touch(SessionRecord rec) throws IOException {
    List<SessionRecord> all = readIndex();
    for (int i = 0; i < all.size(); i++) {
      SessionRecord cur = all.get(i);
      if (sameSession(cur, rec)) {
        all.set(
            i,
            new SessionRecord(
                cur.workerId(),
                cur.kind(),
                cur.cwd(),
                cur.createdAt(),
                Instant.now().toString(),
                cur.pending(),
                cur.title()));
        writeIndex(all);
        return;
      }
    }
  }

  private SessionRecord require(String ref) {
    SessionRecord rec = lookup(ref);
    if (rec == null) {
      throw new StoreException("找不到 session " + ref);
    }
    return rec;
  }

  private SessionRecord lookup(String ref) {
    if (ref == null || ref.isBlank()) {
      return null;
    }
    try {
      for (SessionRecord rec : readIndex()) {
        if (ref.equals(rec.pending())
            || ref.equals(PENDING_PREFIX + rec.pending())
            || ref.equals(rec.workerId())
            || ref.equals(nativeId(rec))) {
          return rec;
        }
      }
    } catch (IOException e) {
      throw new StoreException("读取 session index 失败", e);
    }
    return null;
  }

  private List<SessionRecord> readIndex() throws IOException {
    Path file = sessionsDir().resolve("index.json");
    if (!Files.exists(file)) {
      return new ArrayList<>();
    }
    JsonNode root = indexMapper.readTree(file.toFile());
    List<SessionRecord> out = new ArrayList<>();
    for (JsonNode n : root.path("sessions")) {
      String workerId = n.path("workerId").asText("");
      out.add(
          new SessionRecord(
              workerId,
              n.path("kind").asText(""),
              n.path("cwd").asText(""),
              n.path("createdAt").asText(""),
              n.path("lastAt").asText(""),
              blankToNull(n.path("pending").asText("")),
              blankToNull(n.path("title").asText(""))));
    }
    if (!legacyAliasesMigrated) {
      legacyAliasesMigrated = true;
      boolean changed = false;
      for (int i = 0; i < out.size(); i++) {
        SessionRecord rec = out.get(i);
        if (rec.pending() != null || rec.workerId().isBlank()) {
          continue;
        }
        String localId = legacyLocalId(rec.workerId());
        if (localId == null) {
          continue;
        }
        out.set(
            i,
            new SessionRecord(
                rec.workerId(),
                rec.kind(),
                rec.cwd(),
                rec.createdAt(),
                rec.lastAt(),
                localId,
                rec.title()));
        changed = true;
      }
      if (changed) {
        writeIndex(out);
      }
    }
    return out;
  }

  private String legacyLocalId(String workerId) throws IOException {
    String nativeId = nativeIdOf(workerId);
    if (nativeId.isBlank()) {
      return null;
    }
    Path transcript = jsonl(nativeId);
    if (!Files.isRegularFile(transcript)) {
      return null;
    }
    try (BufferedReader reader = Files.newBufferedReader(transcript, StandardCharsets.UTF_8)) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.isBlank()) {
          continue;
        }
        try {
          String sessionId = events.readTree(line).path("sessionId").asText("").trim();
          return !sessionId.isBlank() && !sessionId.equals(nativeId) && !unsafe(sessionId)
              ? sessionId
              : null;
        } catch (Exception ignored) {
          // Continue to the first valid persisted event.
        }
      }
    }
    return null;
  }

  private void writeIndex(List<SessionRecord> all) throws IOException {
    Files.createDirectories(sessionsDir());
    List<Map<String, Object>> rows = new ArrayList<>();
    for (SessionRecord rec : all) {
      Map<String, Object> row = new LinkedHashMap<>();
      if (rec.workerId() != null && !rec.workerId().isBlank()) {
        row.put("workerId", rec.workerId());
      }
      row.put("kind", rec.kind());
      row.put("cwd", rec.cwd());
      row.put("createdAt", rec.createdAt());
      row.put("lastAt", rec.lastAt());
      if (rec.pending() != null && !rec.pending().isBlank()) {
        row.put("pending", rec.pending());
      }
      if (rec.title() != null && !rec.title().isBlank()) {
        row.put("title", rec.title());
      }
      rows.add(row);
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("sessions", rows);
    atomicWrite(sessionsDir().resolve("index.json"), indexMapper.writeValueAsBytes(body));
  }

  private Path jsonlFor(SessionRecord rec) {
    String nativeId = nativeId(rec);
    if (!nativeId.isBlank()) {
      return jsonl(nativeId);
    }
    return pendingJsonl(rec.pending());
  }

  private Path ndjsonFor(SessionRecord rec) {
    String nativeId = nativeId(rec);
    if (!nativeId.isBlank()) {
      return ndjson(nativeId);
    }
    return pendingNdjson(rec.pending());
  }

  private Path jsonlGuess(String ref) {
    if (unsafe(ref)) {
      return null;
    }
    String id = nativeIdOf(ref);
    if (unsafe(id)) {
      return null;
    }
    Path pending = pendingJsonl(id);
    if (Files.exists(pending)) {
      return pending;
    }
    return jsonl(id);
  }

  private Path sessionsDir() {
    return home.resolve("sessions");
  }

  private Path jsonl(String sessionId) {
    return sessionsDir().resolve(sessionId + ".jsonl");
  }

  private Path ndjson(String sessionId) {
    return sessionsDir().resolve(sessionId + ".ndjson");
  }

  private Path pendingJsonl(String localId) {
    return sessionsDir().resolve(PENDING_PREFIX + localId + ".jsonl");
  }

  private Path pendingNdjson(String localId) {
    return sessionsDir().resolve(PENDING_PREFIX + localId + ".ndjson");
  }

  private List<Map<String, Object>> readJsonl(Path file) {
    try {
      List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
      List<Map<String, Object>> out = new ArrayList<>();
      for (String line : lines) {
        if (line == null || line.isBlank()) {
          continue;
        }
        try {
          @SuppressWarnings("unchecked")
          Map<String, Object> row = events.readValue(line, Map.class);
          if (row != null && !row.isEmpty()) {
            out.add(row);
          }
        } catch (Exception ignored) {
          // skip corrupt lines; restore still returns the rest
        }
      }
      return out;
    } catch (IOException e) {
      throw new StoreException("读取 session 失败", e);
    }
  }

  private void appendLine(Path file, String line) {
    try {
      Files.createDirectories(file.getParent());
      String suffix = line.endsWith("\n") ? line : line + "\n";
      Files.writeString(file, suffix, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (IOException e) {
      throw new StoreException("追加失败", e);
    }
  }

  private static void renameTranscript(Path src, Path dest) throws IOException {
    if (!Files.exists(src)) {
      return;
    }
    if (Files.exists(dest)) {
      throw new StoreException("session 文件已存在，拒绝合并");
    }
    Files.createDirectories(dest.getParent());
    Files.move(src, dest, StandardCopyOption.ATOMIC_MOVE);
  }

  private static void atomicWrite(Path target, byte[] bytes) throws IOException {
    Files.createDirectories(target.getParent());
    Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
    Files.write(tmp, bytes);
    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  static List<Map<String, Object>> mergeAsks(List<Map<String, Object>> raw) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> next : raw) {
      if (isAsk(next)) {
        int idx = lastAskIndex(out, callId(next));
        if (idx >= 0) {
          out.set(idx, mergeAsk(out.get(idx), next));
          continue;
        }
      }
      out.add(next);
    }
    return out;
  }

  static String activity(List<Map<String, Object>> events) {
    String waiting = "";
    for (Map<String, Object> event : events) {
      if ("user".equals(String.valueOf(event.getOrDefault("role", "")))) {
        waiting = "";
        continue;
      }
      if (isAsk(event)) {
        waiting = waitingText(event);
      }
    }
    return waiting;
  }

  private static Map<String, Object> mergeAsk(Map<String, Object> prev, Map<String, Object> next) {
    Map<String, Object> merged = new LinkedHashMap<>(prev);
    merged.putAll(next);
    List<?> nextQ = questions(next);
    List<?> prevQ = questions(prev);
    if (nextQ.isEmpty() && !prevQ.isEmpty()) {
      merged.put("questions", prevQ);
    }
    if (textOf(next, "text").isBlank() && !textOf(prev, "text").isBlank()) {
      merged.put("text", prev.get("text"));
    }
    if (textOf(next, "title").isBlank() && !textOf(prev, "title").isBlank()) {
      merged.put("title", prev.get("title"));
    }
    if (textOf(next, "activity").isBlank() && !textOf(prev, "activity").isBlank()) {
      merged.put("activity", prev.get("activity"));
    }
    if (callId(next).isBlank() && !callId(prev).isBlank()) {
      merged.put("callId", prev.get("callId"));
    }
    if (truthy(prev.get("skipped")) || truthy(next.get("skipped"))) {
      merged.put("skipped", true);
    }
    return merged;
  }

  private static int lastAskIndex(List<Map<String, Object>> items, String callId) {
    for (int i = items.size() - 1; i >= 0; i--) {
      Map<String, Object> item = items.get(i);
      if (!"tool".equals(String.valueOf(item.getOrDefault("role", ""))) || !isAsk(item)) {
        continue;
      }
      if (callId != null && !callId.isBlank()) {
        if (callId.equals(callId(item))) {
          return i;
        }
        continue;
      }
      if (!truthy(item.get("skipped"))) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isAsk(Map<String, Object> event) {
    if (event == null) {
      return false;
    }
    String tool = String.valueOf(event.getOrDefault("tool", "")).toLowerCase();
    if (tool.contains("askquestion")) {
      return true;
    }
    if (!questions(event).isEmpty()) {
      return true;
    }
    String activity = textOf(event, "activity");
    return activity.startsWith("等待用户回答") || activity.startsWith("等待用户确认");
  }

  private static String waitingText(Map<String, Object> event) {
    String activity = textOf(event, "activity");
    if (activity.startsWith("等待用户确认")) {
      return "等待用户回答" + activity.substring("等待用户确认".length());
    }
    if (activity.startsWith("等待用户回答")) {
      return activity;
    }
    String prompt = textOf(event, "text");
    if (prompt.isBlank()) {
      List<?> qs = questions(event);
      if (!qs.isEmpty() && qs.getFirst() instanceof Map<?, ?> q) {
        Object p = q.get("prompt");
        prompt = p == null ? "" : p.toString().trim();
      }
    }
    return waitingActivity(prompt, null);
  }

  private static String waitingActivity(String prompt, List<?> questions) {
    String text = prompt == null ? "" : prompt.trim();
    if (text.isBlank() && questions != null && !questions.isEmpty() && questions.getFirst() instanceof Map<?, ?> q) {
      Object p = q.get("prompt");
      text = p == null ? "" : p.toString().trim();
    }
    if (text.isBlank()) {
      return "等待用户回答";
    }
    String one = text.replace('\n', ' ');
    return "等待用户回答：" + (one.length() > 40 ? one.substring(0, 40) + "…" : one);
  }

  private static List<?> questions(Map<String, Object> event) {
    Object q = event.get("questions");
    return q instanceof List<?> list ? list : List.of();
  }

  private static String usableEventId(Map<String, Object> event) {
    if (event == null) {
      return UUID.randomUUID().toString();
    }
    Object raw = event.get("id");
    if (!(raw instanceof String id) || id.isBlank() || id.length() > 80) {
      return UUID.randomUUID().toString();
    }
    for (int i = 0; i < id.length(); i++) {
      char c = id.charAt(i);
      if (c != '-' && !Character.isLetterOrDigit(c)) {
        return UUID.randomUUID().toString();
      }
    }
    return id;
  }

  private static String callId(Map<String, Object> event) {
    Object id = event.get("callId");
    return id == null ? "" : id.toString();
  }

  private static String textOf(Map<String, Object> event, String key) {
    Object v = event.get(key);
    return v == null ? "" : v.toString().trim();
  }

  private static boolean truthy(Object v) {
    return Boolean.TRUE.equals(v) || "true".equalsIgnoreCase(String.valueOf(v));
  }

  private static int indexOfPending(List<SessionRecord> all, String localId) {
    for (int i = 0; i < all.size(); i++) {
      if (localId.equals(all.get(i).pending())) {
        return i;
      }
    }
    return -1;
  }

  private static int indexOfRef(List<SessionRecord> all, String ref) {
    if (ref == null || ref.isBlank()) {
      return -1;
    }
    for (int i = 0; i < all.size(); i++) {
      SessionRecord rec = all.get(i);
      if (ref.equals(rec.pending())
          || ref.equals(PENDING_PREFIX + rec.pending())
          || ref.equals(rec.workerId())
          || ref.equals(nativeId(rec))) {
        return i;
      }
    }
    return -1;
  }

  private static void deleteQuietly(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      throw new StoreException("删除 session 失败", e);
    }
  }

  private static boolean sameSession(SessionRecord a, SessionRecord b) {
    if (a.pending() != null && !a.pending().isBlank() && a.pending().equals(b.pending())) {
      return true;
    }
    return !nullToEmpty(a.workerId()).isBlank() && a.workerId().equals(b.workerId());
  }

  static String refOf(SessionRecord rec) {
    if (rec == null) {
      return "";
    }
    if (rec.workerId() != null && !rec.workerId().isBlank()) {
      return rec.workerId();
    }
    if (rec.pending() != null && !rec.pending().isBlank()) {
      return rec.pending();
    }
    return nativeId(rec);
  }

  private static String eventSessionId(SessionRecord rec) {
    String nativeId = nativeId(rec);
    return nativeId.isBlank() ? nullToEmpty(rec.pending()) : nativeId;
  }

  private static String nativeId(SessionRecord rec) {
    return nativeIdOf(rec.workerId());
  }

  private static String nativeIdOf(String workerIdOrSessionId) {
    if (workerIdOrSessionId == null || workerIdOrSessionId.isBlank()) {
      return "";
    }
    int colon = workerIdOrSessionId.indexOf(':');
    if (colon > 0 && colon < workerIdOrSessionId.length() - 1) {
      return workerIdOrSessionId.substring(colon + 1);
    }
    return workerIdOrSessionId.startsWith(PENDING_PREFIX)
        ? workerIdOrSessionId.substring(PENDING_PREFIX.length())
        : workerIdOrSessionId;
  }

  private static boolean unsafe(String id) {
    return id == null
        || id.isBlank()
        || id.indexOf('/') >= 0
        || id.indexOf('\\') >= 0
        || id.contains("..");
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
  }

  private static String nullToEmpty(String s) {
    return s == null ? "" : s;
  }

  private static Path homeOf(Store store) {
    return store instanceof FileStore fs ? fs.home() : FileStore.defaultHome();
  }
}
