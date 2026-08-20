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
  void thinkingDeltaStreamsAsThinkingEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"thinking\",\"subtype\":\"delta\",\"text\":\"用户希望优化 acting\",\"timestamp_ms\":1}")
            .orElseThrow();
    assertEquals("thinking", event.type());
    assertEquals("用户希望优化 acting", event.text());
    assertFalse(event.complete());
  }

  @Test
  void thinkingCompletedSealsTheThought() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse("{\"type\":\"thinking\",\"subtype\":\"completed\",\"timestamp_ms\":2}")
            .orElseThrow();
    assertEquals("thinking", event.type());
    assertTrue(event.complete());
  }

  @Test
  void activityIgnoresThinkingDeltas() {
    assertEquals(
        "Reading a.java",
        ChatDisplayParser.activity(
            java.util.List.of(
                "{\"type\":\"thinking\",\"subtype\":\"delta\",\"text\":\"先看代码\",\"timestamp_ms\":1}",
                "{\"type\":\"tool_call\",\"subtype\":\"started\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"a.java\"}}}}")));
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
  void readOffsetAndLimitBecomeStartAndEndLine() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"web/src/ChatUi.test.ts\",\"offset\":176,\"limit\":22},\"result\":{\"success\":{\"totalLines\":900}}}}}")
            .orElseThrow();
    assertEquals(176, event.toCard().get("startLine"));
    assertEquals(197, event.toCard().get("endLine"));
    assertEquals(900, event.totalLines());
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
    assertEquals("a", event.toCard().get("oldString"));
    assertEquals("b", event.toCard().get("newString"));
    assertEquals("Editing src/Auth.java", event.activity());
  }

  @Test
  void editCompletedActivityIsEdited() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-edit\",\"tool_call\":{\"editToolCall\":{\"args\":{\"path\":\"src/Auth.java\",\"old_string\":\"landing?: boolean;\\n  onNotice: (msg: string | null) => void;\",\"new_string\":\"landing?: boolean;\\n  onDraftChange?: (text: string) => void;\\n  onNotice: (msg: string | null) => void;\"},\"result\":{\"success\":{}}}}}")
            .orElseThrow();
    assertEquals("tool.completed", event.type());
    assertEquals("Edited src/Auth.java", event.activity());
    assertTrue(String.valueOf(event.toCard().get("oldString")).contains("onNotice"));
    assertTrue(String.valueOf(event.toCard().get("newString")).contains("onDraftChange"));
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
  void qoderAssistantTextBecomesAssistantEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"message\":{\"id\":\"m1\",\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"Hi there!\"}]}}")
            .orElseThrow();
    assertEquals("assistant", event.type());
    assertEquals("Hi there!", event.text());
  }

  @Test
  void codexCommandItemsBecomeToolLifecycleEvents() {
    ChatDisplayEvent started = ChatDisplayParser.parse(
            "{\"type\":\"item.started\",\"item\":{\"id\":\"item_1\",\"type\":\"command_execution\",\"command\":\"rg -n SSE\"}}")
        .orElseThrow();
    ChatDisplayEvent completed = ChatDisplayParser.parse(
            "{\"type\":\"item.completed\",\"item\":{\"id\":\"item_1\",\"type\":\"command_execution\",\"command\":\"rg -n SSE\",\"aggregated_output\":\"src/api.ts:1\"}}")
        .orElseThrow();
    assertEquals("tool.started", started.type());
    assertEquals("tool.completed", completed.type());
    assertEquals("item_1", completed.callId());
    assertEquals("Bash", completed.tool());
  }

  @Test
  void codexAgentMessageItemsBecomeAssistantEvents() {
    ChatDisplayEvent event = ChatDisplayParser.parse(
            "{\"type\":\"item.completed\",\"item\":{\"id\":\"item_2\",\"type\":\"agent_message\",\"text\":\"分析完成\"}}")
        .orElseThrow();
    assertEquals("assistant", event.type());
    assertEquals("分析完成", event.text());
  }

  @Test
  void codexAppServerAgentMessageDeltaUsesItemIdAsTheAssistantSegmentIdentity() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"itemId\":\"message-1\",\"delta\":\"Hello\"}}")
            .orElseThrow();

    assertEquals("assistant", event.type());
    assertEquals("message-1", event.callId());
    assertEquals("Hello", event.text());
    assertFalse(event.complete());
  }

  @Test
  void codexAppServerPreservesWhitespaceOnlyAssistantAndReasoningDeltas() {
    ChatDisplayEvent assistant =
        ChatDisplayParser.parse(
                "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"itemId\":\"message-1\",\"delta\":\" \"}}")
            .orElseThrow();
    ChatDisplayEvent reasoning =
        ChatDisplayParser.parse(
                "{\"method\":\"item/reasoning/textDelta\",\"params\":{\"threadId\":\"thread-1\",\"turnId\":\"turn-1\",\"itemId\":\"reasoning-1\",\"contentIndex\":0,\"delta\":\"\\n\"}}")
            .orElseThrow();

    assertEquals(" ", assistant.text());
    assertEquals("\n", reasoning.text());
  }

  @Test
  void qoderStreamToolUseStartsToolCard() {
    ChatDisplayEvent event = ChatDisplayParser.parse(
            "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_start\",\"content_block\":{\"type\":\"tool_use\",\"id\":\"call_1\",\"name\":\"Read\",\"input\":{\"file_path\":\"README.md\"}}}}")
        .orElseThrow();
    assertEquals("tool.started", event.type());
    assertEquals("call_1", event.callId());
    assertEquals("Read", event.tool());
    assertEquals("README.md", event.path());
  }

  @Test
  void qoderTaskProgressBecomesAnAgentProgressCardWithParentMetadata() {
    ChatDisplayEvent event = ChatDisplayParser.parse(
            "{\"type\":\"system\",\"task_id\":\"task-1\",\"tool_use_id\":\"call-agent\",\"description\":\"Read ChatDisplayParser.java\",\"last_tool_name\":\"Read\",\"subagent_type\":\"Explore\",\"subtype\":\"task_progress\"}")
        .orElseThrow();
    assertEquals("agent.progress", event.type());
    assertEquals("call-agent", event.callId());
    assertEquals("Agent", event.tool());
    assertEquals("Read ChatDisplayParser.java", event.text());
    assertEquals("task-1", event.extra().get("taskId"));
    assertEquals("Explore", event.extra().get("subagentType"));
    assertEquals("Read", event.extra().get("lastToolName"));
  }

  @Test
  void qoderAssistantThinkingBecomesThinkingEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"message\":{\"id\":\"m1\",\"role\":\"assistant\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"先看代码\"}]}}")
            .orElseThrow();
    assertEquals("thinking", event.type());
    assertEquals("先看代码", event.text());
  }

  @Test
  void streamEventThinkingDeltaBecomesThinkingEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"先看\"}}}")
            .orElseThrow();
    assertEquals("thinking", event.type());
    assertEquals("先看", event.text());
    assertFalse(event.complete());
  }

  @Test
  void streamEventTextDeltaBecomesAssistantEvent() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"你好\"}}}")
            .orElseThrow();
    assertEquals("assistant", event.type());
    assertEquals("你好", event.text());
    assertFalse(event.complete());
  }

  @Test
  void streamEventMessageStopClosesThought() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"stream_event\",\"event\":{\"type\":\"message_stop\"}}")
            .orElseThrow();
    assertEquals("thinking", event.type());
    assertTrue(event.complete());
  }

  @Test
  void streamEventInputJsonDeltaIsIgnored() {
    assertTrue(
        ChatDisplayParser.parse(
                "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{}\"}}}")
            .isEmpty());
  }

  @Test
  void unhandledStreamEventIsDroppedNotStderr() {
    assertTrue(
        ChatDisplayParser.parse(
                "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\"}}}")
            .isEmpty());
  }

  @Test
  void qoderAssistantToolUseBecomesToolStarted() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"parent_tool_use_id\":\"agent-1\",\"message\":{\"id\":\"m1\",\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"call_1\",\"name\":\"Read\",\"input\":{\"file_path\":\"src/Auth.java\",\"offset\":10,\"limit\":20}}]}}")
            .orElseThrow();
    assertEquals("tool.started", event.type());
    assertEquals("call_1", event.callId());
    assertEquals("Read", event.tool());
    assertEquals("src/Auth.java", event.path());
    assertEquals(10, event.toCard().get("startLine"));
    assertEquals(29, event.toCard().get("endLine"));
    assertEquals("agent-1", event.extra().get("parentToolUseId"));
  }

  @Test
  void qoderUserToolResultBecomesToolCompleted() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"call_1\",\"content\":\"file body here\",\"tool_use_result\":{\"exitCode\":0}}]}}")
            .orElseThrow();
    assertEquals("tool.completed", event.type());
    assertEquals("call_1", event.callId());
    assertEquals("file body here", event.text());
    assertEquals(0, event.toCard().get("exitCode"));
  }

  @Test
  void qoderBashToolDescriptionUsesCommand() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"call_2\",\"name\":\"Bash\",\"input\":{\"command\":\"ls -la\",\"description\":\"list files\"}}]}}")
            .orElseThrow();
    assertEquals("Bash", event.tool());
    assertEquals("list files", event.text());
  }

  @Test
  void qoderToolResultClipsLongContent() {
    String longContent = "a".repeat(500);
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"call_3\",\"content\":\"" + longContent + "\"}]}}")
            .orElseThrow();
    assertTrue(event.text().endsWith("…"));
    assertTrue(event.text().length() < longContent.length());
  }

  @Test
  void ignoresMalformedUnknownAndResult() {
    assertTrue(ChatDisplayParser.parse("not-json").isEmpty());
    assertTrue(ChatDisplayParser.parse("{\"type\":\"nope\"}").isEmpty());
    assertTrue(ChatDisplayParser.parse("{\"type\":\"result\",\"subtype\":\"success\"}").isEmpty());
    ChatDisplayEvent init =
        ChatDisplayParser.parse("{\"type\":\"system\",\"subtype\":\"init\"}").orElseThrow();
    assertEquals("activity", init.type());
    assertEquals("Starting agent…", init.text());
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

  @Test
  void appServerTurnFailedRendersNestedTurnError() {
    ChatDisplayEvent event =
        ChatDisplayParser.parse(
                "{\"method\":\"turn/failed\",\"params\":{\"turnId\":\"turn-1\",\"turn\":{\"error\":{\"message\":\"turn failed\"}}}}")
            .orElseThrow();

    assertEquals("tool.completed", event.type());
    assertEquals("turn-1:error", event.callId());
    assertEquals("Error", event.tool());
    assertEquals("turn failed", event.text());
  }
}
