package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.store.FileStore;
import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionJournalTest {
  @TempDir Path tmp;

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void writesMainAndTaskEventFilesWithCorrelationAndSequence() throws Exception {
    Store store = new FileStore(tmp);
    Loop loop = store.create("g", "alpha", "alpha", "/bin/a", "beta");
    SessionJournal journal = new SessionJournal(store);

    journal.input(loop.getId(), "main", "req-1", "chat", "sess-a", "hello");
    journal.stream(
        loop.getId(),
        "main",
        "req-1",
        "chat",
        "sess-a",
        new WorkerTypes.StreamEvent("assistant", "sess-a", false, false, "hi"));
    journal.input(loop.getId(), "t1", "req-2", "spawn", null, "do work");
    journal.terminal(loop.getId(), "t1", "req-2", "spawn", "sess-b", 0, "success");

    Path loopDir = store.artifacts(loop.getId()).dir();
    assertTrue(Files.isRegularFile(loopDir.resolve("events/main.ndjson")));
    assertTrue(Files.isRegularFile(loopDir.resolve("events/tasks/t1.ndjson")));

    JsonNode first = mapper.readTree(store.readEvents(loop.getId(), "main").getFirst());
    assertEquals("input", first.path("event").asText());
    assertEquals("req-1", first.path("requestId").asText());
    assertEquals(loop.getId(), first.path("loopId").asText());
    assertEquals("main", first.path("taskId").asText());
    assertEquals("chat", first.path("mode").asText());
    assertEquals("sess-a", first.path("sessionId").asText());
    assertEquals(1, first.path("sequence").asLong());
    assertFalse(first.path("timestamp").asText().isBlank());
    assertEquals("hello", first.path("input").asText());

    JsonNode second = mapper.readTree(store.readEvents(loop.getId(), "main").get(1));
    assertEquals("assistant", second.path("event").asText());
    assertEquals(2, second.path("sequence").asLong());
    assertEquals("hi", second.path("text").asText());
  }

  @Test
  void hasAssistantOrToolIgnoresInputAndProcessEvents() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("g", "alpha", "alpha", "/bin/a", "beta");
    SessionJournal journal = new SessionJournal(store);

    journal.input(loop.getId(), "t1", "req", "spawn", null, "go");
    journal.process(loop.getId(), "t1", "req", "spawn", "s1", 9L);
    assertFalse(journal.hasAssistantOrTool(loop.getId(), "t1"));

    journal.stream(
        loop.getId(),
        "t1",
        "req",
        "spawn",
        "s1",
        new WorkerTypes.StreamEvent("tool_call.started", "s1", false, false, null));
    assertTrue(journal.hasAssistantOrTool(loop.getId(), "t1"));
  }

  @Test
  void transcriptIsBoundedAndIncludesPriorTurns() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("g", "alpha", "alpha", "/bin/a", "beta");
    SessionJournal journal = new SessionJournal(store);
    journal.input(loop.getId(), "main", "r1", "chat", "s", "ask");
    journal.stream(
        loop.getId(),
        "main",
        "r1",
        "chat",
        "s",
        new WorkerTypes.StreamEvent("assistant", "s", false, false, "a".repeat(20_000)));

    String transcript = journal.transcript(loop.getId(), "main");
    assertTrue(transcript.contains("ask"));
    assertTrue(transcript.length() <= SessionJournal.MAX_REPLAY_CHARS);
  }
}
