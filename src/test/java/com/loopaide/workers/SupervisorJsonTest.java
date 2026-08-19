package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SupervisorJsonTest {
  @Test
  void parsesUserFacingAssistantTextFromEnvelope() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"","tasks":[],"continues":[],"notes":"","assistantText":"你是想说 jo，还是打错了？"}
            """);

    assertEquals("你是想说 jo，还是打错了？", turn.assistantText());
  }

  @Test
  void parseBareJson() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"补测试","tasks":[{"id":"t1","title":"写测试","assignee":"cursor","prompt":"go","dependsOn":[]}],"continues":[],"notes":"ok"}
            """);
    assertEquals("补测试", turn.goal());
    assertEquals(1, turn.tasks().size());
    assertEquals("t1", turn.tasks().getFirst().id());
    assertEquals("cursor", turn.tasks().getFirst().assignee());
    assertEquals("ok", turn.notes());
    assertEquals("f4", turn.tasks().getFirst().stage());
    assertEquals(List.of(), turn.criteria());
    assertEquals("", turn.design());
  }

  @Test
  void parseLastJsonFence() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            说明如下
            ```json
            {"goal":"先忽略"}
            ```
            ```json
            {"goal":"补测试","tasks":[],"continues":[{"taskId":"t1","prompt":"继续修"}]}
            ```
            """);
    assertEquals("补测试", turn.goal());
    assertEquals("t1", turn.continues().getFirst().taskId());
  }

  @Test
  void parseEmbeddedJsonObject() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            好的，监督结果如下：
            {"goal":"e2e-smoke","tasks":[{"id":"t1","title":"冒烟文档","assignee":"cursor","prompt":"","dependsOn":[]}],"continues":[],"notes":"e2e"}
            不要改文件。
            """);
    assertEquals("e2e-smoke", turn.goal());
    assertEquals("t1", turn.tasks().getFirst().id());
  }

  @Test
  void unparseableIsChinese() {
    WorkerException ex = assertThrows(WorkerException.class, () -> SupervisorJson.parse("不是 JSON"));
    assertTrue(ex.getMessage().contains("无法解析"));
  }

  @Test
  void invalidTopLevelDoesNotAcceptNestedTaskObject() {
    String invalid =
        """
        回复
        ```json
        {"goal":"g","criteria":[{"id":"C1","text":"包含"未转义引号""}],"tasks":[{"id":"t1","title":"任务","assignee":"cursor","prompt":"go","dependsOn":[]}]}
        ```
        """;

    WorkerException ex = assertThrows(WorkerException.class, () -> SupervisorJson.parse(invalid));
    assertTrue(ex.getMessage().contains("无法解析"));
  }

  @Test
  void parseStageOnTask() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"补登录","tasks":[{"id":"t1","title":"写前端","assignee":"cursor","prompt":"ui","dependsOn":[],"stage":"f4"},{"id":"t5","title":"验收","assignee":"codex","prompt":"verify","dependsOn":["t1"],"stage":"f5"}],"continues":[],"notes":"已齐"}
            """);
    assertEquals("f4", turn.tasks().get(0).stage());
    assertEquals("f5", turn.tasks().get(1).stage());
  }

  @Test
  void missingStageDefaultsToF4() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"g","tasks":[{"id":"t1","title":"旧任务","assignee":"cursor","prompt":"go","dependsOn":[]}]}
            """);
    assertEquals("f4", turn.tasks().getFirst().stage());
  }

  @Test
  void blankStageDefaultsToF4() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"g","tasks":[{"id":"t1","title":"空白段","assignee":"cursor","prompt":"go","dependsOn":[],"stage":"  "}]}
            """);
    assertEquals("f4", turn.tasks().getFirst().stage());
  }

  @Test
  void parseCriteriaAndDesign() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"补登录","criteria":[{"id":"C1","text":"登录成功","cite":"src/Auth.java:88"},{"id":"C2","text":"失败有提示"}],"design":"前后端正交拆","tasks":[{"id":"t1","title":"前端","assignee":"cursor","prompt":"ui","dependsOn":[],"stage":"f4"}],"continues":[{"taskId":"t9","prompt":"再试"}],"notes":"仍缺 prompt"}
            """);
    assertEquals(2, turn.criteria().size());
    assertEquals("C1", turn.criteria().get(0).id());
    assertEquals("登录成功", turn.criteria().get(0).text());
    assertEquals("src/Auth.java:88", turn.criteria().get(0).cite());
    assertEquals("C2", turn.criteria().get(1).id());
    assertEquals("失败有提示", turn.criteria().get(1).text());
    assertEquals("", turn.criteria().get(1).cite());
    assertEquals("前后端正交拆", turn.design());
    assertEquals("t9", turn.continues().getFirst().taskId());
    assertEquals("再试", turn.continues().getFirst().prompt());
    assertEquals("", turn.verify());
    assertEquals("", turn.decisions());
    assertEquals("", turn.exit());
  }

  @Test
  void parseVerifyDecisionsExit() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"g","tasks":[],"notes":"ok","verify":"- C1: pass 测过","decisions":"前后端拆","exit":"next: f3"}
            """);
    assertEquals("- C1: pass 测过", turn.verify());
    assertEquals("前后端拆", turn.decisions());
    assertEquals("next: f3", turn.exit());
  }

  @Test
  void missingCriteriaAndDesignAreEmpty() {
    SupervisorTurn turn =
        SupervisorJson.parse(
            """
            {"goal":"g","tasks":[],"continues":[],"notes":""}
            """);
    assertEquals(List.of(), turn.criteria());
    assertEquals("", turn.design());
    assertEquals("", turn.verify());
    assertEquals("", turn.decisions());
    assertEquals("", turn.exit());
  }

  @Test
  void loopSpecPromptIsOnClasspath() throws Exception {
    try (var in = SupervisorTurn.class.getResourceAsStream("/prompts/loop-spec.txt")) {
      assertNotNull(in, "prompts/loop-spec.txt must be on the classpath");
      String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(body.contains("已齐"));
      assertTrue(body.contains("仍缺"));
      assertTrue(body.contains("missing_goal"));
      assertTrue(body.contains("missing_criteria"));
      assertTrue(body.contains("unparseable_tasks"));
      assertTrue(body.contains("cyclic_graph"));
      assertTrue(body.contains("missing_assignee"));
      assertTrue(body.contains("missing_prompt"));
      assertTrue(body.contains("no_act_work"));
      assertTrue(body.contains("invalid_citation"));
      assertTrue(body.contains("f5"));
      assertTrue(body.contains("普通用户可读文本"));
      assertTrue(body.contains("禁止自己写业务代码"));
      assertTrue(body.contains("超出当前 loop 范围"));
      assertFalse(body.contains("字符串内的引号必须转义"));
      assertFalse(body.isBlank());
    }
  }
}
