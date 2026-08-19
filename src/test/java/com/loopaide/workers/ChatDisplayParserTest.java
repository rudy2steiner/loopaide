package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatDisplayParserTest {
  @Test
  void appendsAssistantDeltaWhenTimestampPresentAndNoModelCallId() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}")
            .orElseThrow();
    assertEquals("assistant", event.type());
    assertEquals("你好", event.text());
    assertNull(event.callId());
  }

  @Test
  void assistantFlushWithModelCallIdIsCompleteSnapshot() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"model_call_id\":\"abc\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}")
            .orElseThrow();
    assertEquals("assistant", event.type());
    assertEquals("你好", event.text());
    assertTrue(event.complete());
  }

  @Test
  void reconnectRetryIsControlEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse("{\"type\":\"retry\",\"subtype\":\"starting\",\"attempt\":1}").orElseThrow();
    assertEquals("retry", event.type());
  }

  @Test
  void ignoresAssistantWithoutTimestamp() {
    assertTrue(
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}")
            .isEmpty());
  }

  @Test
  void readCompletedShowsPathAndTotalLinesNotFileBody() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"content\":\"SECRET_FILE_BODY\\npackage com.example;\\npublic class Auth {}\",\"totalLines\":54}}}}}")
            .orElseThrow();
    assertEquals("tool.completed", event.type());
    assertEquals("read", event.tool());
    assertEquals("src/Auth.java", event.path());
    assertEquals(54, event.totalLines());
    assertEquals("c-read", event.callId());
    assertFalse(String.valueOf(event.text()).contains("SECRET_FILE_BODY"));
    assertFalse(String.valueOf(event.text()).contains("package com.example"));
  }

  @Test
  void writeStartedAppearsAsCardWithPath() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"call_id\":\"c-write\",\"tool_call\":{\"writeToolCall\":{\"args\":{\"path\":\"src/Auth.java\",\"contents\":\"FULL_FILE_CONTENTS\\npackage com.example;\"}}}}")
            .orElseThrow();
    assertEquals("tool.started", event.type());
    assertEquals("write", event.tool());
    assertEquals("src/Auth.java", event.path());
    assertEquals("c-write", event.callId());
    assertNull(event.totalLines());
    assertFalse(String.valueOf(event.text()).contains("FULL_FILE_CONTENTS"));
  }

  @Test
  void editStartedAppearsAsCardWithPath() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"call_id\":\"c-edit\",\"tool_call\":{\"editToolCall\":{\"args\":{\"path\":\"src/Auth.java\",\"old_string\":\"a\",\"new_string\":\"b\"}}}}")
            .orElseThrow();
    assertEquals("tool.started", event.type());
    assertEquals("edit", event.tool());
    assertEquals("src/Auth.java", event.path());
    assertEquals("c-edit", event.callId());
  }

  @Test
  void startedAndCompletedShareCallId() {
    ChatDisplayEvent started =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"call_id\":\"c-write\",\"tool_call\":{\"writeToolCall\":{\"args\":{\"path\":\"src/Auth.java\"}}}}")
            .orElseThrow();
    ChatDisplayEvent completed =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-write\",\"tool_call\":{\"writeToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"linesCreated\":3}}}}}")
            .orElseThrow();
    assertEquals("c-write", started.callId());
    assertEquals(started.callId(), completed.callId());
    assertEquals("tool.started", started.type());
    assertEquals("tool.completed", completed.type());
  }

  @Test
  void activityReadingPathFromReadCard() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"totalLines\":54}}}}}")
            .orElseThrow();
    assertEquals("Reading src/Auth.java", event.activity());
  }

  @Test
  void activityExploredFilesFromGrep() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-grep\",\"tool_call\":{\"grepToolCall\":{\"args\":{\"pattern\":\"foo\"},\"result\":{\"success\":{\"totalFiles\":13}}}}}")
            .orElseThrow();
    assertEquals("Explored 13 files, 1 search", event.activity());
    assertEquals(13, event.totalLines());
  }

  @Test
  void latestActivityWalksLogLines() {
    String activity =
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"a.java\"}}}}",
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"tool_call\":{\"grepToolCall\":{\"args\":{\"pattern\":\"x\"},\"result\":{\"success\":{\"totalFiles\":13}}}}}"));
    assertEquals("Explored 13 files, 1 search", activity);
  }

  @Test
  void activityIgnoresAssistantDeltas() {
    assertEquals(
        "Reading a.java",
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"a.java\"}}}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":1,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"`\"}]}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":2,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"``\"}]}}")));
    assertEquals(
        "",
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"assistant\",\"timestamp_ms\":1,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"} ```\"}]}}")));
  }

  @Test
  void ignoresMalformedUnknownAndResult() {
    assertTrue(ChatDisplayParser.parse("not-json").isEmpty());
    assertTrue(ChatDisplayParser.parse("{\"type\":\"nope\"}").isEmpty());
    assertTrue(ChatDisplayParser.parse("{\"type\":\"result\",\"subtype\":\"success\"}").isEmpty());
    assertTrue(ChatDisplayParser.parse("{\"type\":\"system\",\"subtype\":\"init\"}").isEmpty());
  }

  @Test
  void interactionQueryRequestIsWaitingForUserConfirmation() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                """
                {"type":"interaction_query","subtype":"request","query_type":"askQuestionInteractionQuery","query":{"id":0,"askQuestionInteractionQuery":{"args":{"questions":[{"id":"viz_scope","prompt":"你希望可视化哪些内容？","options":[{"id":"dag","label":"任务 DAG"}]}]},"toolCallId":"c-ask"}}}
                """)
            .orElseThrow();
    assertEquals("tool.started", event.type());
    assertEquals("askQuestion", event.tool());
    assertEquals("c-ask", event.callId());
    assertEquals("等待用户回答：你希望可视化哪些内容？", event.activity());
    @SuppressWarnings("unchecked")
    java.util.List<java.util.Map<String, Object>> questions =
        (java.util.List<java.util.Map<String, Object>>) event.toCard().get("questions");
    assertEquals(1, questions.size());
    assertEquals("viz_scope", questions.getFirst().get("id"));
    assertEquals("你希望可视化哪些内容？", questions.getFirst().get("prompt"));
    @SuppressWarnings("unchecked")
    java.util.List<java.util.Map<String, Object>> options =
        (java.util.List<java.util.Map<String, Object>>) questions.getFirst().get("options");
    assertEquals("dag", options.getFirst().get("id"));
    assertEquals("任务 DAG", options.getFirst().get("label"));
  }

  @Test
  void askQuestionToolCallIsWaitingForUserConfirmation() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                """
                {"type":"tool_call","subtype":"started","call_id":"c-ask","tool_call":{"askQuestionToolCall":{"args":{"questions":[{"id":"skill_ui_context","prompt":"「skill 选中的效果不好看」——你指的是哪里？"}]}}}}
                """)
            .orElseThrow();
    assertEquals("askQuestion", event.tool());
    assertEquals("等待用户回答：「skill 选中的效果不好看」——你指的是哪里？", event.activity());
  }

  @Test
  void plainUsageLimitLineBecomesAssistantText() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "ActionRequiredError: You've hit your usage limit You've saved $799 on API model usage this month with Pro+. Switch to a different model or set a Spend Limit to continue with Sonnet.")
            .orElseThrow();
    assertEquals("assistant", event.type());
    assertTrue(event.text().contains("You've hit your usage limit"));
    assertFalse(event.text().startsWith("ActionRequiredError:"));
  }

  @Test
  void unansweredAskQuestionStaysWaitingThroughSkipAndTurnEnd() {
    String activity =
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"a.java\"}}}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"q1\",\"prompt\":\"你希望可视化哪些内容？\"}]}}}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"response\",\"query_type\":\"askQuestionInteractionQuery\",\"response\":{\"askQuestionInteractionResponse\":{\"result\":{\"rejected\":{\"reason\":\"Questions skipped by the user, continue with the information you already have\"}}}}}",
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-ask\",\"tool_call\":{\"askQuestionToolCall\":{\"args\":{\"questions\":[{\"id\":\"q1\",\"prompt\":\"你希望可视化哪些内容？\"}]},\"result\":{\"rejected\":{\"reason\":\"Questions skipped by the user\"}}}}}",
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"b.java\"}}}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":1,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"请确认范围\"}]}}",
                "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}"));
    assertEquals("等待用户回答：你希望可视化哪些内容？", activity);
  }

  @Test
  void nextUserTurnClearsWaitingAfterUnansweredAsk() {
    String activity =
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\"}]}}}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"response\",\"query_type\":\"askQuestionInteractionQuery\",\"response\":{\"askQuestionInteractionResponse\":{\"result\":{\"rejected\":{\"reason\":\"Questions skipped by the user\"}}}}}",
                "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}",
                "{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"我选择任务 DAG\"}]}}",
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"a.java\"}}}}"));
    assertEquals("Reading a.java", activity);
  }

  @Test
  void persistedChatAskStaysWaitingUntilLaterUserTurn() {
    String waiting =
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"role\":\"user\",\"text\":\"做可视化\"}",
                "{\"role\":\"tool\",\"tool\":\"askQuestion\",\"text\":\"你希望可视化哪些内容？\",\"activity\":\"等待用户确认：你希望可视化哪些内容？\"}",
                "{\"role\":\"tool\",\"tool\":\"read\",\"path\":\"b.java\",\"activity\":\"Reading b.java\"}",
                "{\"role\":\"assistant\",\"text\":\"请确认范围\"}"));
    assertEquals("等待用户回答：你希望可视化哪些内容？", waiting);
    assertEquals(
        "Reading a.java",
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"role\":\"tool\",\"tool\":\"askQuestion\",\"text\":\"你希望可视化哪些内容？\"}",
                "{\"role\":\"user\",\"text\":\"我选择任务 DAG\"}",
                "{\"role\":\"tool\",\"tool\":\"read\",\"path\":\"a.java\",\"activity\":\"Reading a.java\"}")));
  }

  @Test
  void interactionQueryResponseMarksAskQuestionSkipped() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                """
                {"type":"interaction_query","subtype":"response","query_type":"askQuestionInteractionQuery","response":{"askQuestionInteractionResponse":{"result":{"rejected":{"reason":"Questions skipped by the user, continue with the information you already have"}}}}}
                """)
            .orElseThrow();
    assertEquals("askQuestion", event.tool());
    assertTrue(event.skippedAsk());
    assertEquals(true, event.toCard().get("skipped"));
  }
}
