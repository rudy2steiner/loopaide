package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentIoLogTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void inputContainsCorrelationAndSessionFields() throws Exception {
    String line =
        AgentIoLog.input(
            "req-1",
            "domain-watch",
            "main",
            "cursor",
            "plan",
            "native-7",
            "cursor:native-7",
            Path.of("/tmp/repo"),
            "line one\nline two");

    JsonNode json = mapper.readTree(line);
    assertEquals("agent.input", json.path("event").asText());
    assertEquals("req-1", json.path("requestId").asText());
    assertEquals("domain-watch", json.path("loopId").asText());
    assertEquals("main", json.path("taskId").asText());
    assertEquals("cursor", json.path("kind").asText());
    assertEquals("plan", json.path("mode").asText());
    assertEquals("native-7", json.path("sessionId").asText());
    assertEquals("cursor:native-7", json.path("workerId").asText());
    assertEquals("/tmp/repo", json.path("cwd").asText());
    assertEquals("line one\nline two", json.path("input").asText());
    assertEquals(17, json.path("inputChars").asInt());
    assertFalse(json.path("truncated").asBoolean());
  }

  @Test
  void outputIsBoundedAndReportsOriginalLength() throws Exception {
    String body = "x".repeat(AgentIoLog.MAX_BODY_CHARS + 25);
    String line =
        AgentIoLog.output(
            "req-2",
            "domain-watch",
            "t1",
            "codex",
            "agent",
            "thread-9",
            "codex:thread-9",
            Path.of("/tmp/repo"),
            4312L,
            0,
            "success",
            1250L,
            body);

    JsonNode json = mapper.readTree(line);
    assertEquals("agent.output", json.path("event").asText());
    assertEquals(4312L, json.path("pid").asLong());
    assertEquals(0, json.path("exitCode").asInt());
    assertEquals("success", json.path("status").asText());
    assertEquals(1250L, json.path("durationMs").asLong());
    assertEquals(body.length(), json.path("outputChars").asInt());
    assertEquals(AgentIoLog.MAX_BODY_CHARS, json.path("output").asText().length());
    assertTrue(json.path("truncated").asBoolean());
  }
}
