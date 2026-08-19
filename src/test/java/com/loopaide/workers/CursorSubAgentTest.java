package com.loopaide.workers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CursorSubAgentTest {
  @Test
  void parseInitBindsSessionId() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent
            .parseLine(
                "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"8d8a12cb-aa45-4bf4-b93f-36ee8c58c225\"}")
            .orElseThrow();
    assertEquals("system.init", event.type());
    assertEquals("8d8a12cb-aa45-4bf4-b93f-36ee8c58c225", event.nativeSessionId());
    assertEquals("cursor:8d8a12cb-aa45-4bf4-b93f-36ee8c58c225", agent.formatWorkerId(event.nativeSessionId()));
    assertFalse(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseResultSuccessIsTerminal() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}").orElseThrow();
    assertTrue(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseResultErrorIsFailure() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerTypes.StreamEvent error =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true}").orElseThrow();
    assertTrue(error.terminalFailure());
    WorkerTypes.StreamEvent fail =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"fail\",\"is_error\":false}").orElseThrow();
    assertTrue(fail.terminalFailure());
  }

  @Test
  void unknownTypeAndMalformedAreIgnored() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    assertTrue(agent.parseLine("{\"type\":\"nope\"}").isEmpty());
    assertTrue(agent.parseLine("not-json").isEmpty());
  }

  @Test
  void parseLineKeepsCursorUsageLimitText() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent
            .parseLine(
                "ActionRequiredError: You've hit your usage limit You've saved $799 on API model usage this month with Pro+. Switch to a different model or set a Spend Limit to continue with Sonnet. Your usage limits will reset when your monthly cycle ends on 9/5/2026.")
            .orElseThrow();
    assertEquals("cli.error", event.type());
    assertTrue(event.text().contains("You've hit your usage limit"));
    assertTrue(event.text().contains("continue with Sonnet"));
    assertFalse(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseLineIgnoresAssistantDeltas() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    assertTrue(
        agent
            .parseLine(
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}")
            .isEmpty());
    assertTrue(
        agent
            .parseLine(
                "{\"type\":\"assistant\",\"model_call_id\":\"m1\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"你好\"}]}}")
            .isEmpty());
  }

  @Test
  void parseLineStillReturnsToolCallWithoutScoring() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent.parseLine("{\"type\":\"tool_call\",\"subtype\":\"started\",\"call_id\":\"c1\"}").orElseThrow();
    assertEquals("tool_call.started", event.type());
    assertFalse(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void discoverMissingBinaryIsEmpty() {
    assertTrue(new CursorSubAgent("/no/such/path").discover().isEmpty());
  }

  @Test
  void spawnAndResumeUsePrintMode(@TempDir Path dir) throws Exception {
    Path bin = fakeBin(dir, "agent");
    CursorSubAgent agent = new CursorSubAgent(dir.toString());
    Path cwd = Path.of("/tmp/ws");
    WorkerTypes.SpawnSpec spawn = agent.spawn(new WorkerTypes.SpawnRequest("补测试", cwd));
    assertEquals(bin.toAbsolutePath().normalize().toString(), spawn.argv().getFirst());
    assertTrue(spawn.argv().contains("-p"));
    assertTrue(spawn.argv().contains("--trust"));
    assertTrue(spawn.argv().contains("--workspace"));
    assertTrue(spawn.argv().contains("stream-json"));
    assertTrue(spawn.argv().contains("--stream-partial-output"));
    assertTrue(spawn.argv().contains("--force"));
    assertTrue(spawn.argv().contains("--approve-mcps"));
    assertFalse(spawn.argv().contains("--yolo"));
    assertFalse(spawn.argv().contains("create-chat"));
    assertTrue(spawn.argv().indexOf("--stream-partial-output") < spawn.argv().indexOf("--"));

    WorkerTypes.SpawnSpec resume =
        agent.resume(new WorkerTypes.ResumeRequest("8d8a12cb-aa45-4bf4-b93f-36ee8c58c225", "继续", cwd));
    assertTrue(resume.argv().contains("--resume=8d8a12cb-aa45-4bf4-b93f-36ee8c58c225"));
    assertTrue(resume.argv().contains("-p"));
    assertTrue(resume.argv().contains("--stream-partial-output"));
    assertTrue(resume.argv().indexOf("--stream-partial-output") < resume.argv().indexOf("--"));

    WorkerTypes.PtySpec pty =
        agent.attachPty(new WorkerTypes.AttachRequest("8d8a12cb-aa45-4bf4-b93f-36ee8c58c225", cwd));
    assertTrue(pty.argv().contains("--resume=8d8a12cb-aa45-4bf4-b93f-36ee8c58c225"));
    assertTrue(pty.argv().contains("--trust"));
    assertFalse(pty.argv().contains("-p"));
    assertFalse(pty.argv().contains("--force"));
    assertFalse(pty.argv().contains("--approve-mcps"));
  }

  @Test
  void askAndPlanModesPassCliModeAndDropForce(@TempDir Path dir) throws Exception {
    fakeBin(dir, "agent");
    CursorSubAgent agent = new CursorSubAgent(dir.toString());
    Path cwd = Path.of("/tmp/ws");

    WorkerTypes.SpawnSpec ask =
        agent.spawn(new WorkerTypes.SpawnRequest("这是什么", cwd, "ask", "composer-2"));
    assertTrue(ask.argv().contains("--mode"));
    assertEquals("ask", ask.argv().get(ask.argv().indexOf("--mode") + 1));
    assertTrue(ask.argv().contains("--model"));
    assertEquals("composer-2", ask.argv().get(ask.argv().indexOf("--model") + 1));
    assertFalse(ask.argv().contains("--force"));
    assertTrue(ask.argv().indexOf("--mode") < ask.argv().indexOf("--"));

    WorkerTypes.SpawnSpec plan = agent.spawn(new WorkerTypes.SpawnRequest("拆一下", cwd, "plan", null));
    assertEquals("plan", plan.argv().get(plan.argv().indexOf("--mode") + 1));
    assertFalse(plan.argv().contains("--force"));
    assertFalse(plan.argv().contains("--model"));

    WorkerTypes.SpawnSpec agentMode = agent.spawn(new WorkerTypes.SpawnRequest("改代码", cwd, "agent", null));
    assertFalse(agentMode.argv().contains("--mode"));
    assertTrue(agentMode.argv().contains("--force"));

    WorkerTypes.SpawnSpec resumeAsk =
        agent.resume(new WorkerTypes.ResumeRequest("sess-1", "再问", cwd, "ask", null));
    assertTrue(resumeAsk.argv().contains("--resume=sess-1"));
    assertEquals("ask", resumeAsk.argv().get(resumeAsk.argv().indexOf("--mode") + 1));
    assertFalse(resumeAsk.argv().contains("--force"));
  }

  @Test
  void spawnWithoutBinaryIsChinese() {
    CursorSubAgent agent = new CursorSubAgent("/none");
    WorkerException ex =
        assertThrows(
            WorkerException.class,
            () -> agent.spawn(new WorkerTypes.SpawnRequest("x", Path.of("."))));
    assertTrue(ex.getMessage().contains("未找到"));
  }

  @Test
  void prefersAgentOverCursorAgent(@TempDir Path dir) throws Exception {
    fakeBin(dir, "cursor-agent");
    Path agentBin = fakeBin(dir, "agent");
    CursorSubAgent sub = new CursorSubAgent(dir.toString());
    assertEquals(agentBin.toAbsolutePath().normalize(), sub.discover().orElseThrow().binary());
  }

  static Path fakeBin(Path dir, String name) throws Exception {
    Path bin = dir.resolve(name);
    Files.writeString(bin, "#!/bin/sh\n");
    bin.toFile().setExecutable(true);
    return bin;
  }
}
