package com.loopaide.session;

import com.loopaide.workers.CursorSubAgent;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmSessionNamerTest {
  @TempDir Path tmp;

  private SessionStore store;
  private SubAgent cursor;
  private LlmSessionNamer namer;
  private final List<WorkerTypes.SpawnRequest> spawns = new CopyOnWriteArrayList<>();
  private final List<WorkerTypes.ResumeRequest> resumes = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setup() {
    store = new SessionStore(tmp);
    cursor = mockCursor();
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(cursor);
    namer = new LlmSessionNamer(store, registry);
  }

  @Test
  void namesSessionWithHiddenAskSpawnAndDoesNotListAnotherSession() throws Exception {
    SessionRecord rec = store.create("cursor", tmp.toString());
    String user = "实现 truncate_number 并补测试";
    store.appendUser(rec.pending(), user);
    SessionRecord bound = store.bind(rec.pending(), "native-chat");
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              return catSpec(initAndResult("title-native", "实现数字截断"));
            });
    when(cursor.resume(any()))
        .thenAnswer(
            inv -> {
              resumes.add(inv.getArgument(0));
              return catSpec(initAndResult("should-not", "no"));
            });

    namer.name(bound, user, "先写测试");

    assertEquals(1, spawns.size());
    assertEquals("ask", spawns.getFirst().cliMode());
    assertEquals("composer-2.5", spawns.getFirst().model());
    assertTrue(spawns.getFirst().prompt().contains("实现 truncate_number"));
    assertTrue(spawns.getFirst().prompt().contains("先写测试"));
    assertEquals(0, resumes.size());
    assertEquals(1, store.list().size());
    assertEquals("cursor:native-chat", store.list().getFirst().workerId());
    assertEquals("实现数字截断", store.find(bound.workerId()).title());
    assertTrue(Files.notExists(tmp.resolve("sessions").resolve("title-native.jsonl")));
  }

  @Test
  void skipsSpawnWhenUserAlreadyRenamed() throws Exception {
    SessionRecord rec = store.create("cursor", tmp.toString());
    String user = "实现 truncate_number 并补测试";
    store.appendUser(rec.pending(), user);
    store.rename(rec.pending(), "手工名");
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              return catSpec(initAndResult("title-native", "实现数字截断"));
            });

    namer.name(store.find(rec.pending()), user, "先写测试");

    assertEquals(0, spawns.size());
    assertEquals("手工名", store.find(rec.pending()).title());
  }

  private WorkerTypes.SpawnSpec catSpec(String body) throws Exception {
    Path out = Files.createTempFile(tmp, "cli", ".txt");
    Files.writeString(out, body, StandardCharsets.UTF_8);
    return new WorkerTypes.SpawnSpec(List.of("cat", out.toString()), tmp);
  }

  private static String initAndResult(String sessionId, String result) {
    return "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\""
        + sessionId
        + "\"}\n"
        + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\""
        + result
        + "\"}\n";
  }

  private static SubAgent mockCursor() {
    SubAgent cursor = mock(SubAgent.class);
    CursorSubAgent real = new CursorSubAgent("/none");
    when(cursor.kind()).thenReturn("cursor");
    when(cursor.discover())
        .thenReturn(Optional.of(new WorkerTypes.Discovered("cursor", Path.of("/bin/true"))));
    when(cursor.parseLine(any())).thenAnswer(inv -> real.parseLine(inv.getArgument(0)));
    when(cursor.formatWorkerId(any())).thenAnswer(inv -> "cursor:" + inv.getArgument(0));
    return cursor;
  }
}
