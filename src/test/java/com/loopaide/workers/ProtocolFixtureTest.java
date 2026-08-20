package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

  private static List<ChatDisplayEvent> parse(String name) throws IOException {
    Path path = Path.of("src/test/resources/protocol-fixtures", name);
    return Files.readAllLines(path).stream()
        .map(ChatDisplayParser::parse)
        .flatMap(java.util.Optional::stream)
        .filter(event -> !"activity".equals(event.type()))
        .toList();
  }
}
