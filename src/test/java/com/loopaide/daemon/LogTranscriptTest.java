package com.loopaide.daemon;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogTranscriptTest {
  @Test
  void parsesAssistantToolAndResult() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"查流量\"}]}}",
                "{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"开始\"}]}}",
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"mcpToolCall\":{\"args\":{\"description\":\"打开 SEM\",\"toolName\":\"chrome_tabs_create\"}}}}",
                "{\"type\":\"result\",\"subtype\":\"success\",\"result\":\"完成了\"}"));
    assertEquals("user", events.get(0).get("role"));
    assertEquals("查流量", events.get(0).get("text"));
    assertEquals("assistant", events.get(1).get("role"));
    assertEquals("tool", events.get(2).get("role"));
    assertEquals("打开 SEM", events.get(2).get("text"));
    assertEquals("result", events.get(3).get("role"));
  }

  @Test
  void skipsHarnessSpecPromptUserTurns() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"你是 loopaide 的主 agent，只做判断，不要实现业务代码\\nloop-spec skill\"}]}}",
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"把标准写清楚\"}]}}"));
    assertEquals(1, events.size());
    assertEquals("把标准写清楚", events.getFirst().get("text"));
  }

  @Test
  void skipsDuplicateAssistantFlushWithModelCallId() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"model_call_id\":\"abc\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}"));
    assertEquals(1, events.size());
    assertEquals("你好", events.getFirst().get("text"));
  }

  @Test
  void preservesPersistedChatTimestampForElapsedTime() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"role\":\"user\",\"text\":\"hi\",\"at\":\"2026-08-18T09:00:00Z\"}",
                "{\"role\":\"tool\",\"tool\":\"Write\",\"path\":\"goal.md\",\"text\":\"goal.md\",\"at\":\"2026-08-18T09:00:04Z\"}",
                "{\"role\":\"assistant\",\"text\":\"完成\",\"at\":\"2026-08-18T09:00:12Z\"}"));

    assertEquals(3, events.size());
    assertEquals("2026-08-18T09:00:00Z", events.get(0).get("at"));
    assertEquals("goal.md", events.get(1).get("path"));
    assertEquals("2026-08-18T09:00:12Z", events.get(2).get("at"));
  }

  @Test
  void readCompletedCardHasPathAndLineCountNotFileBody() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"content\":\"SECRET_FILE_BODY\\npackage com.example;\",\"totalLines\":54}}}}}"));
    assertEquals(1, events.size());
    assertEquals("tool", events.getFirst().get("role"));
    assertEquals("src/Auth.java", events.getFirst().get("path"));
    assertEquals(54, events.getFirst().get("totalLines"));
    assertEquals("c-read", events.getFirst().get("callId"));
    assertFalse(String.valueOf(events.getFirst().get("text")).contains("SECRET_FILE_BODY"));
    assertEquals("Reading src/Auth.java", LogTranscript.activity(List.of(
        "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"content\":\"SECRET_FILE_BODY\",\"totalLines\":54}}}}}")));
  }

  @Test
  void writeStartedAppearsAsCardBeforeComplete() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"call_id\":\"c-write\",\"tool_call\":{\"writeToolCall\":{\"args\":{\"path\":\"src/Auth.java\",\"contents\":\"FULL_FILE_CONTENTS\"}}}}"));
    assertEquals("tool", events.getFirst().get("role"));
    assertEquals("src/Auth.java", events.getFirst().get("path"));
    assertEquals("tool.started", events.getFirst().get("type"));
    assertTrue(String.valueOf(events.getFirst().get("activity")).contains("Writing"));
    assertFalse(String.valueOf(events.getFirst().get("text")).contains("FULL_FILE_CONTENTS"));
  }

  @Test
  void skipsSessionJournalNdjson() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "{\"event\":\"input\",\"requestId\":\"r1\",\"loopId\":\"a1\",\"taskId\":\"main\",\"mode\":\"chat\",\"sessionId\":\"s1\",\"timestamp\":\"2026-08-18T12:00:00Z\",\"input\":\"secret prompt\",\"sequence\":1}",
                "{\"event\":\"assistant\",\"requestId\":\"r1\",\"loopId\":\"a1\",\"type\":\"assistant\",\"text\":\"内部 journal 文本\",\"sequence\":2}",
                "{\"role\":\"assistant\",\"text\":\"用户可见回复\",\"at\":\"2026-08-18T12:00:01Z\"}"));
    assertEquals(1, events.size());
    assertEquals("用户可见回复", events.getFirst().get("text"));
    assertFalse(String.valueOf(events).contains("secret prompt"));
    assertFalse(String.valueOf(events).contains("内部 journal 文本"));
  }

  @Test
  void mainTranscriptPlacesAskAfterLatestMatchingUserIgnoringModePrefix() {
    List<Map<String, Object>> events =
        LogTranscript.mainEvents(
            List.of(
                "{\"role\":\"user\",\"text\":\"最早一句\"}",
                "{\"role\":\"assistant\",\"text\":\"先随便回\"}",
                "{\"role\":\"user\",\"text\":\"先不要动手改代码。我接下来要做一个可视化，但范围还没定：DAG、时间线、还是两者都要？用 AskQuestion 列出选项让我选，等我确认后再继续。\"}",
                "{\"role\":\"assistant\",\"text\":\"又被自动 skip。范围仍按两者都要，不改代码。\"}"),
            List.of(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"mode=chat\\n先不要动手改代码。我接下来要做一个可视化，但范围还没定：DAG、时间线、还是两者都要？用 AskQuestion 列出选项让我选，等我确认后再继续。\"}]}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\",\"options\":[{\"id\":\"dag\",\"label\":\"任务 DAG\"},{\"id\":\"both\",\"label\":\"两者都要\"}]}]},\"toolCallId\":\"c-latest\"}}}"));
    assertEquals("最早一句", events.get(0).get("text"));
    assertEquals("user", events.get(2).get("role"));
    assertEquals("askQuestion", events.get(3).get("tool"));
    assertEquals("c-latest", events.get(3).get("callId"));
    assertEquals("assistant", events.get(4).get("role"));
    assertEquals(1, events.stream().filter(event -> "askQuestion".equals(event.get("tool"))).count());
  }

  @Test
  void mainTranscriptKeepsAskQuestionFromNdjsonWhenChatOmitsIt() {
    List<Map<String, Object>> events =
        LogTranscript.mainEvents(
            List.of(
                "{\"role\":\"user\",\"text\":\"做可视化\"}",
                "{\"role\":\"assistant\",\"text\":\"请确认范围\"}"),
            List.of(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"做可视化\"}]}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\",\"options\":[{\"id\":\"dag\",\"label\":\"任务 DAG\"}]}]},\"toolCallId\":\"c-ask\"}}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":1,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"请确认范围\"}]}}"));
    assertEquals("user", events.get(0).get("role"));
    assertEquals("tool", events.get(1).get("role"));
    assertEquals("askQuestion", events.get(1).get("tool"));
    assertEquals("c-ask", events.get(1).get("callId"));
    assertEquals("你希望可视化哪些内容？", events.get(1).get("text"));
    assertEquals("assistant", events.get(2).get("role"));
    assertEquals(3, events.size());
  }

  @Test
  void mainTranscriptDoesNotDuplicatePersistedAskQuestion() {
    List<Map<String, Object>> events =
        LogTranscript.mainEvents(
            List.of(
                "{\"role\":\"user\",\"text\":\"做可视化\"}",
                "{\"role\":\"tool\",\"tool\":\"askQuestion\",\"callId\":\"c-ask\",\"text\":\"你希望可视化哪些内容？\",\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\"}]}",
                "{\"role\":\"assistant\",\"text\":\"请确认范围\"}"),
            List.of(
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\"}]},\"toolCallId\":\"c-ask\"}}}"));
    assertEquals(3, events.size());
    assertEquals("askQuestion", events.get(1).get("tool"));
  }

  @Test
  void surfacesCursorUsageLimitAsAssistantText() {
    List<Map<String, Object>> events =
        LogTranscript.events(
            List.of(
                "ActionRequiredError: You've hit your usage limit You've saved $799 on API model usage this month with Pro+. Switch to a different model or set a Spend Limit to continue with Sonnet."));
    assertEquals(1, events.size());
    assertEquals("assistant", events.getFirst().get("role"));
    assertTrue(String.valueOf(events.getFirst().get("text")).contains("You've hit your usage limit"));
  }
}
