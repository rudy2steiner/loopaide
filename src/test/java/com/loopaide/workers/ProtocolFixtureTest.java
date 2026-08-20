package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolFixtureTest {
  @Test
  void qoderComplexFixturePreservesThinkingToolAndAssistantSequence() throws IOException {
    List<ChatDisplayEvent> events = parse("qoder-complex.ndjson");

    assertEquals(
        List.of("thinking", "tool.started", "tool.completed", "assistant", "tool.started", "tool.completed"),
        events.stream().map(ChatDisplayEvent::type).toList());
    assertEquals("qoder-call-1", events.get(1).callId());
    assertEquals("qoder-call-1", events.get(2).callId());
    assertEquals("src/main.ts", events.get(1).path());
    assertEquals("已读取入口文件，接下来检查测试。", events.get(3).text());
  }

  @Test
  void codexComplexFixturePreservesToolLifecycleAndFinalSnapshots() throws IOException {
    List<ChatDisplayEvent> events = parse("codex-complex.ndjson");

    assertEquals(
        List.of("tool.started", "tool.completed", "tool.started", "tool.completed", "assistant", "assistant"),
        events.stream().map(ChatDisplayEvent::type).toList());
    assertEquals("codex-call-1", events.get(0).callId());
    assertEquals("codex-call-1", events.get(1).callId());
    assertTrue(events.get(4).complete());
    assertEquals("已完成协议链路分析。", events.get(5).text());
  }

  @Test
  void codexAppServerFixturePreservesThinkingToolPlanAndAssistantArrivalOrder() throws IOException {
    List<ChatDisplayEvent> events = parse("codex-app-server-turn.ndjson");

    assertEquals(
        List.of("thinking", "tool.started", "tool.started", "tool.completed", "tool.started", "assistant", "assistant"),
        events.stream().map(ChatDisplayEvent::type).toList());
    assertEquals("reasoning-1", events.get(0).callId());
    assertEquals("command-1", events.get(1).callId());
    assertEquals("command-1", events.get(2).callId());
    assertEquals("command-1", events.get(3).callId());
    assertEquals("turn-app-1:plan", events.get(4).callId());
    assertEquals("Plan", events.get(4).tool());
    assertEquals("message-1", events.get(5).callId());
    assertEquals("message-1", events.get(6).callId());
    assertTrue(events.get(6).complete());
  }

  @Test
  void codexAppServerFixtureAlsoRetainsMethodAndThreadInWorkerEvents() throws IOException {
    CodexSubAgent agent = new CodexSubAgent("/none");
    List<WorkerTypes.StreamEvent> events =
        Files.readAllLines(Path.of("src/test/resources/protocol-fixtures", "codex-app-server-turn.ndjson"))
            .stream()
            .map(agent::parseLine)
            .flatMap(java.util.Optional::stream)
            .toList();

    assertEquals(
        List.of(
            "thread/started",
            "item/started",
            "item/reasoning/summaryTextDelta",
            "item/started",
            "item/completed",
            "item/started",
            "item/agentMessage/delta",
            "item/completed",
            "turn/completed"),
        events.stream().map(WorkerTypes.StreamEvent::type).toList());
    assertEquals("thread-app-1", events.getFirst().nativeSessionId());
    assertEquals("thread-app-1", events.get(1).nativeSessionId());
    assertEquals("Inspecting the parser", events.get(2).text());
    assertEquals("Protocol rendering is ready.", events.get(7).text());
    assertTrue(events.getLast().terminalSuccess());
  }

  @Test
  void codexAppServerErrorsKeepMessagesUntilTurnCompletedEndsLifecycle() {
    CodexSubAgent agent = new CodexSubAgent("/none");
    WorkerTypes.StreamEvent retryable =
        agent.parseLine(
                "{\"method\":\"error\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"error\":{\"message\":\"temporary failure\"},\"willRetry\":true}}")
            .orElseThrow();
    WorkerTypes.StreamEvent terminal =
        agent.parseLine(
                "{\"method\":\"error\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"error\":{\"message\":\"permanent failure\"},\"willRetry\":false}}")
            .orElseThrow();
    WorkerTypes.StreamEvent failed =
        agent.parseLine(
                "{\"method\":\"turn/failed\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"turn\":{\"error\":{\"message\":\"turn failed\"}}}}")
            .orElseThrow();
    WorkerTypes.StreamEvent completed =
        agent.parseLine(
                "{\"method\":\"turn/completed\",\"params\":{\"turn\":{\"id\":\"turn-1\"}}}")
            .orElseThrow();

    assertFalse(retryable.terminalFailure());
    assertEquals("temporary failure", retryable.text());
    assertFalse(terminal.terminalFailure());
    assertEquals("permanent failure", terminal.text());
    assertFalse(failed.terminalFailure());
    assertEquals("turn failed", failed.text());
    assertTrue(completed.terminalSuccess());
  }

  private static List<ChatDisplayEvent> parse(String name) throws IOException {
    Path path = Path.of("src/test/resources/protocol-fixtures", name);
    return Files.readAllLines(path).stream()
        .map(ChatDisplayParser::parse)
        .flatMap(java.util.Optional::stream)
        .filter(event -> !"activity".equals(event.type()))
        .toList();
  }
}
