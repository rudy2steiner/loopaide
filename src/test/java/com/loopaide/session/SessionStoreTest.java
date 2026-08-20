package com.loopaide.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import com.loopaide.store.StoreException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionStoreTest {
  @TempDir Path tmp;

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void storeServiceIsASpringComponent() {
    assertNotNull(SessionStore.class.getAnnotation(Component.class));
  }

  @Test
  void userLineLandsOnPendingThenRenameUpdatesIndex() throws Exception {
    SessionStore store = new SessionStore(tmp);
    Path cwd = tmp.resolve("ws");
    Files.createDirectories(cwd);

    SessionRecord pending = store.create("cursor", cwd.toString(), "可视化");
    assertNotNull(pending.pending());
    assertEquals("cursor", pending.kind());
    assertEquals(cwd.toString(), pending.cwd());
    assertTrue(pending.workerId() == null || pending.workerId().isBlank());

    store.appendUser(pending.pending(), "先不要动手改代码");

    Path pendingFile = tmp.resolve("sessions").resolve("_pending-" + pending.pending() + ".jsonl");
    assertTrue(Files.isRegularFile(pendingFile), "user line must hit disk before CLI session_id");
    String pendingBody = Files.readString(pendingFile, StandardCharsets.UTF_8);
    assertTrue(pendingBody.contains("先不要动手改代码"));
    assertTrue(pendingBody.contains("\"role\":\"user\""));
    JsonNode pendingIndex = mapper.readTree(tmp.resolve("sessions").resolve("index.json").toFile());
    JsonNode pendingRow = pendingIndex.path("sessions").get(0);
    assertEquals(pending.pending(), pendingRow.path("pending").asText());
    assertEquals("cursor", pendingRow.path("kind").asText());
    assertEquals(cwd.toString(), pendingRow.path("cwd").asText());
    assertFalse(pendingRow.path("createdAt").asText("").isBlank());
    assertFalse(pendingRow.path("lastAt").asText("").isBlank());
    assertEquals("可视化", pendingRow.path("title").asText());

    SessionRecord bound = store.bind(pending.pending(), "native-sess-1");
    assertEquals("cursor:native-sess-1", bound.workerId());
    assertEquals(pending.pending(), bound.pending());
    assertTrue(Files.notExists(pendingFile));
    Path sessionFile = tmp.resolve("sessions").resolve("native-sess-1.jsonl");
    assertTrue(Files.isRegularFile(sessionFile));
    assertTrue(Files.readString(sessionFile, StandardCharsets.UTF_8).contains("先不要动手改代码"));

    JsonNode index = mapper.readTree(tmp.resolve("sessions").resolve("index.json").toFile());
    JsonNode row = index.path("sessions").get(0);
    assertEquals("cursor:native-sess-1", row.path("workerId").asText());
    assertEquals("cursor", row.path("kind").asText());
    assertEquals(cwd.toString(), row.path("cwd").asText());
    assertEquals(pending.pending(), row.path("pending").asText());
    assertFalse(row.path("createdAt").asText("").isBlank());
    assertFalse(row.path("lastAt").asText("").isBlank());
  }

  @Test
  void boundSessionRemainsReadableByItsOriginalLocalIdAfterReload() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString());
    String localId = pending.pending();
    store.appendUser(localId, "deep-linked message");
    store.bind(localId, "native-deep-link");

    SessionStore reloaded = new SessionStore(tmp);
    SessionRecord resolved = reloaded.find(localId);
    SessionSnapshot snapshot = reloaded.get(localId);

    assertNotNull(resolved);
    assertEquals("cursor:native-deep-link", resolved.workerId());
    assertEquals(localId, resolved.pending());
    assertEquals(1, snapshot.events().size());
    assertEquals("deep-linked message", snapshot.events().get(0).get("text"));
  }

  @Test
  void reloadRecoversLegacyLocalIdFromTheMigratedTranscript() throws Exception {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("qodercli", tmp.toString());
    String localId = pending.pending();
    store.appendUser(localId, "legacy deep link");
    store.bind(localId, "legacy-native");

    Path indexFile = tmp.resolve("sessions").resolve("index.json");
    JsonNode index = mapper.readTree(indexFile.toFile());
    ((com.fasterxml.jackson.databind.node.ObjectNode) index.path("sessions").get(0)).remove("pending");
    mapper.writerWithDefaultPrettyPrinter().writeValue(indexFile.toFile(), index);

    SessionStore reloaded = new SessionStore(tmp);
    SessionRecord resolved = reloaded.find(localId);

    assertNotNull(resolved);
    assertEquals("qodercli:legacy-native", resolved.workerId());
    assertEquals(localId, resolved.pending());
    assertEquals("legacy deep link", reloaded.get(localId).events().get(0).get("text"));
  }

  @Test
  void askAndSkipSurviveReloadWithQuestionsMergedByCallId() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString());
    store.appendUser(pending.pending(), "做可视化");
    SessionRecord bound = store.bind(pending.pending(), "sess-ask");
    store.appendAsk(
        bound.workerId(),
        "c-ask",
        "你希望可视化哪些内容？",
        List.of(
            Map.of(
                "id",
                "viz_scope",
                "prompt",
                "你希望可视化哪些内容？",
                "options",
                List.of(Map.of("id", "dag", "label", "任务 DAG")))));
    store.appendAskSkip(bound.workerId(), "c-ask");
    store.appendAssistant(bound.workerId(), "范围仍按两者都要");

    Path jsonl = tmp.resolve("sessions").resolve("sess-ask.jsonl");
    List<String> lines = readLines(jsonl);
    assertEquals(2, lines.stream().filter(line -> line.contains("\"tool\":\"askQuestion\"")).count());
    assertEquals(2, lines.stream().filter(line -> line.contains("\"callId\":\"c-ask\"")).count());
    assertTrue(lines.stream().anyMatch(line -> line.contains("\"skipped\":true")));

    SessionStore reloaded = new SessionStore(tmp);
    SessionSnapshot snap = reloaded.get("cursor:sess-ask");
    assertEquals(3, snap.events().size());
    Map<String, Object> ask = snap.events().get(1);
    assertEquals("tool", ask.get("role"));
    assertEquals("askQuestion", ask.get("tool"));
    assertEquals("c-ask", ask.get("callId"));
    assertEquals(Boolean.TRUE, ask.get("skipped"));
    assertEquals("你希望可视化哪些内容？", ask.get("text"));
    assertTrue(ask.get("questions") instanceof List<?> questions && !questions.isEmpty());
    assertEquals("assistant", snap.events().get(2).get("role"));

    SessionSnapshot byNativeId = reloaded.get("sess-ask");
    assertEquals(snap.events().size(), byNativeId.events().size());
    assertEquals("askQuestion", byNativeId.events().get(1).get("tool"));
  }

  @Test
  void missingSessionFileReturnsEmptyEvents() {
    SessionStore store = new SessionStore(tmp);
    SessionSnapshot snap = store.get("missing-session");
    assertNotNull(snap.events());
    assertTrue(snap.events().isEmpty());
    assertTrue(snap.activity() == null || snap.activity().isBlank());
  }

  @Test
  void restoreDoesNotImportLoopChatJsonlOrNdjson() throws Exception {
    Path loopChat =
        tmp.resolve("loopspec").resolve("loops").resolve("loop-1").resolve("chat.jsonl");
    Files.createDirectories(loopChat.getParent());
    Files.writeString(
        loopChat,
        "{\"role\":\"user\",\"text\":\"loop chat 不该出现\"}\n",
        StandardCharsets.UTF_8);

    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("codex", tmp.toString());
    store.appendUser(pending.pending(), "session 用户句");
    SessionRecord bound = store.bind(pending.pending(), "sess-ndjson");
    store.appendNdjson(
        bound.workerId(),
        "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"prompt\":\"ndjson 提问\"}]},\"toolCallId\":\"c-ndjson\"}}}");

    SessionSnapshot snap = store.get("codex:sess-ndjson");
    assertEquals(1, snap.events().size());
    assertEquals("session 用户句", snap.events().getFirst().get("text"));
    assertFalse(String.valueOf(snap.events()).contains("loop chat 不该出现"));
    assertFalse(String.valueOf(snap.events()).contains("ndjson 提问"));
    assertTrue(Files.isRegularFile(tmp.resolve("sessions").resolve("sess-ndjson.ndjson")));
  }

  @Test
  void listIncludesWaitingActivityAndClearsAfterUserReply() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString(), "可视化");
    SessionRecord bound = store.bind(pending.pending(), "sess-list");
    store.appendAsk(
        bound.workerId(),
        "c-ask",
        "范围？",
        List.of(Map.of("id", "q1", "prompt", "范围？")));
    store.appendAskSkip(bound.workerId(), "c-ask");

    List<SessionListItem> waiting = store.listWithActivity();
    assertEquals(1, waiting.size());
    assertEquals("cursor:sess-list", waiting.getFirst().workerId());
    assertEquals("cursor", waiting.getFirst().kind());
    assertTrue(waiting.getFirst().activity().startsWith("等待用户回答"));
    assertTrue(waiting.getFirst().activity().contains("范围？"));
    assertEquals("可视化", waiting.getFirst().title());

    store.appendUser(bound.workerId(), "我选择任务 DAG");
    SessionListItem cleared = store.listWithActivity().getFirst();
    assertFalse(cleared.activity().startsWith("等待用户回答"));
  }

  @Test
  void skippedAskStillWaitsUntilUserReply() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString());
    store.appendUser(pending.pending(), "做可视化");
    SessionRecord bound = store.bind(pending.pending(), "sess-wait");
    store.appendAsk(
        bound.workerId(),
        "c-ask",
        "你希望可视化哪些内容？",
        List.of(Map.of("id", "q1", "prompt", "你希望可视化哪些内容？")));
    store.appendAskSkip(bound.workerId(), "c-ask");
    store.appendAssistant(bound.workerId(), "先按两者都要");

    SessionSnapshot waiting = store.get(bound.workerId());
    assertTrue(waiting.activity().startsWith("等待用户回答"));
    assertTrue(waiting.activity().contains("你希望可视化哪些内容？"));
    assertEquals("askQuestion", waiting.events().get(1).get("tool"));

    SessionStore reloaded = new SessionStore(tmp);
    assertTrue(reloaded.get("sess-wait").activity().startsWith("等待用户回答"));

    store.appendUser(bound.workerId(), "我选择任务 DAG");
    SessionSnapshot cleared = store.get(bound.workerId());
    assertFalse(cleared.activity().startsWith("等待用户回答"));
    assertEquals("user", cleared.events().getLast().get("role"));
  }

  @Test
  void restoreReadsEveryLineWithoutTruncationWindow() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString());
    SessionRecord bound = store.bind(pending.pending(), "sess-long");
    IntStream.rangeClosed(1, 350)
        .forEach(i -> store.appendUser(bound.workerId(), "msg-" + i));

    SessionSnapshot snap = new SessionStore(tmp).get("cursor:sess-long");
    assertEquals(350, snap.events().size());
    assertEquals("msg-1", snap.events().getFirst().get("text"));
    assertEquals("msg-350", snap.events().getLast().get("text"));
  }

  @Test
  void firstUserMessageFillsBlankTitleAndKeepsExistingTitle() throws Exception {
    SessionStore store = new SessionStore(tmp);
    SessionRecord blank = store.create("cursor", tmp.toString());
    store.appendUser(blank.pending(), "实现截断函数并补测试用例，不要改别的文件");
    assertEquals("实现截断函数并补测试用例，不要改", store.find(blank.pending()).title());
    assertEquals(
        "实现截断函数并补测试用例，不要改", store.listWithActivity().getFirst().title());

    store.appendUser(blank.pending(), "第二句不该改标题");
    assertEquals("实现截断函数并补测试用例，不要改", store.find(blank.pending()).title());

    SessionRecord named = store.create("cursor", tmp.toString(), "可视化");
    store.appendUser(named.pending(), "实现截断函数并补测试用例，不要改别的文件");
    assertEquals("可视化", store.find(named.pending()).title());
  }

  @Test
  void generatedTitleReplacesPlaceholderButNotManualRename() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord rec = store.create("cursor", tmp.toString());
    String user = "实现截断函数并补测试用例，不要改别的文件";
    store.appendUser(rec.pending(), user);
    assertEquals("实现截断函数并补测试用例，不要改", store.find(rec.pending()).title());

    SessionRecord generated = store.applyGeneratedTitle(rec.pending(), user, "「实现数字截断」");
    assertEquals("实现数字截断", generated.title());

    store.rename(rec.pending(), "我自己起的名");
    SessionRecord skipped = store.applyGeneratedTitle(rec.pending(), user, "不该覆盖");
    assertEquals("我自己起的名", skipped.title());

    SessionRecord generic = store.create("cursor", tmp.toString());
    store.appendUser(generic.pending(), user);
    assertEquals(
        "实现截断函数并补测试用例，不要改",
        store.applyGeneratedTitle(generic.pending(), user, "新对话").title());
  }

  @Test
  void renameUpdatesIndexTitleAndRejectsBlank() throws Exception {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString(), "可视化");
    SessionRecord bound = store.bind(pending.pending(), "sess-rename");

    SessionRecord renamed = store.rename(bound.workerId(), "  新标题  ");
    assertEquals("新标题", renamed.title());
    JsonNode row = mapper.readTree(tmp.resolve("sessions").resolve("index.json").toFile()).path("sessions").get(0);
    assertEquals("新标题", row.path("title").asText());
    assertEquals("新标题", store.listWithActivity().getFirst().title());

    assertThrows(StoreException.class, () -> store.rename(bound.workerId(), "   "));
    assertThrows(StoreException.class, () -> store.rename("missing", "还在"));
  }

  @Test
  void setCwdBindsWorkspaceAndRejectsBlank() throws Exception {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", "");
    assertEquals("", pending.cwd());

    Path ws = tmp.resolve("proj");
    Files.createDirectories(ws);
    SessionRecord bound = store.setCwd(pending.pending(), ws.toString());
    assertEquals(ws.toAbsolutePath().normalize().toString(), bound.cwd());
    JsonNode row = mapper.readTree(tmp.resolve("sessions").resolve("index.json").toFile()).path("sessions").get(0);
    assertEquals(ws.toAbsolutePath().normalize().toString(), row.path("cwd").asText());
    assertEquals(ws.toAbsolutePath().normalize().toString(), store.listWithActivity().getFirst().cwd());

    assertThrows(StoreException.class, () -> store.setCwd(pending.pending(), "   "));
    assertThrows(StoreException.class, () -> store.setCwd("missing", ws.toString()));
  }

  @Test
  void deleteRemovesIndexAndTranscriptsForPendingAndBound() throws Exception {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString(), "待删");
    store.appendUser(pending.pending(), "hello");
    Path pendingFile = tmp.resolve("sessions").resolve("_pending-" + pending.pending() + ".jsonl");
    assertTrue(Files.isRegularFile(pendingFile));

    store.delete(pending.pending());
    assertTrue(store.list().isEmpty());
    assertTrue(Files.notExists(pendingFile));
    assertTrue(Files.notExists(tmp.resolve("sessions").resolve("index.json"))
        || mapper.readTree(tmp.resolve("sessions").resolve("index.json").toFile()).path("sessions").isEmpty());

    SessionRecord next = store.create("cursor", tmp.toString());
    SessionRecord bound = store.bind(next.pending(), "sess-del");
    store.appendUser(bound.workerId(), "keep-not");
    store.appendNdjson(bound.workerId(), "{\"type\":\"debug\"}");
    Path jsonl = tmp.resolve("sessions").resolve("sess-del.jsonl");
    Path ndjson = tmp.resolve("sessions").resolve("sess-del.ndjson");
    assertTrue(Files.isRegularFile(jsonl));
    assertTrue(Files.isRegularFile(ndjson));

    store.delete("cursor:sess-del");
    assertTrue(store.list().isEmpty());
    assertTrue(Files.notExists(jsonl));
    assertTrue(Files.notExists(ndjson));
    assertThrows(StoreException.class, () -> store.delete("cursor:sess-del"));
  }

  @Test
  void appendKeepsCallerEventId() {
    SessionStore store = new SessionStore(tmp);
    SessionRecord pending = store.create("cursor", tmp.toString());
    Map<String, Object> event = new java.util.LinkedHashMap<>();
    event.put("role", "user");
    event.put("text", "hi");
    event.put("id", "msg-client-1");
    Map<String, Object> row = store.append(pending.pending(), event);
    assertEquals("msg-client-1", row.get("id"));
    assertEquals("msg-client-1", store.get(pending.pending()).events().getFirst().get("id"));
  }

  private static List<String> readLines(Path file) {
    try {
      return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
          .filter(line -> !line.isBlank())
          .toList();
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }
}
