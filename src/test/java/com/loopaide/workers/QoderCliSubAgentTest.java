package com.loopaide.workers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QoderCliSubAgentTest {
  @Test
  void parseInitBindsSessionId() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent
            .parseLine(
                "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"41dceaf0-6a10-42d6-8eee-f16f3c14988f\"}")
            .orElseThrow();
    assertEquals("system.init", event.type());
    assertEquals("41dceaf0-6a10-42d6-8eee-f16f3c14988f", event.nativeSessionId());
    assertEquals(
        "qodercli:41dceaf0-6a10-42d6-8eee-f16f3c14988f", agent.formatWorkerId(event.nativeSessionId()));
    assertFalse(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseResultSuccessIsTerminal() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}").orElseThrow();
    assertTrue(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseResultErrorIsFailure() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    WorkerTypes.StreamEvent error =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true}").orElseThrow();
    assertTrue(error.terminalFailure());
    WorkerTypes.StreamEvent fail =
        agent.parseLine("{\"type\":\"result\",\"subtype\":\"fail\",\"is_error\":false}").orElseThrow();
    assertTrue(fail.terminalFailure());
  }

  @Test
  void parseTopLevelErrorIsFailure() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent.parseLine("{\"type\":\"error\",\"message\":\"boom\"}").orElseThrow();
    assertEquals("error", event.type());
    assertTrue(event.terminalFailure());
    assertEquals("boom", event.text());
  }

  @Test
  void unknownTypeAndMalformedAreIgnored() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    assertTrue(agent.parseLine("{\"type\":\"assistant\",\"message\":{}}").isEmpty());
    assertTrue(agent.parseLine("{\"type\":\"nope\"}").isEmpty());
    assertTrue(agent.parseLine("not-json").isEmpty());
  }

  @Test
  void hookEventsAreIgnored() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    assertTrue(
        agent
            .parseLine(
                "{\"type\":\"system\",\"subtype\":\"hook_started\",\"hook_id\":\"h1\",\"session_id\":\"s1\"}")
            .isEmpty());
    assertTrue(
        agent
            .parseLine(
                "{\"type\":\"system\",\"subtype\":\"hook_response\",\"hook_id\":\"h1\",\"session_id\":\"s1\"}")
            .isEmpty());
  }

  @Test
  void discoverMissingBinaryIsEmpty() {
    assertTrue(new QoderCliSubAgent("/no/such/path").discover().isEmpty());
  }

  @Test
  void spawnResumeAttachFlags(@TempDir Path dir) throws Exception {
    Path bin = fakeBin(dir, "qodercli");
    QoderCliSubAgent agent = new QoderCliSubAgent(dir.toString());
    Path cwd = Path.of("/tmp/repo");

    WorkerTypes.SpawnSpec spawn = agent.spawn(new WorkerTypes.SpawnRequest("补登录测试", cwd));
    assertEquals(bin.toAbsolutePath().normalize().toString(), spawn.argv().getFirst());
    assertTrue(spawn.argv().contains("-p"));
    assertTrue(spawn.argv().contains("--output-format"));
    assertTrue(spawn.argv().contains("stream-json"));
    assertTrue(spawn.argv().contains("--permission-mode"));
    assertTrue(spawn.argv().contains("bypass_permissions"));
    assertTrue(spawn.argv().contains("-w"));
    assertTrue(spawn.argv().contains(cwd.toString()));
    assertTrue(spawn.argv().contains("--"));
    assertTrue(spawn.argv().contains("请用中文思考并回答。\n\n补登录测试"));

    WorkerTypes.SpawnSpec resume =
        agent.resume(new WorkerTypes.ResumeRequest("41dceaf0-6a10-42d6-8eee-f16f3c14988f", "继续", cwd));
    assertTrue(resume.argv().contains("-r"));
    assertTrue(resume.argv().contains("41dceaf0-6a10-42d6-8eee-f16f3c14988f"));
    assertTrue(resume.argv().contains("--output-format"));
    assertTrue(resume.argv().contains("stream-json"));

    WorkerTypes.PtySpec pty =
        agent.attachPty(new WorkerTypes.AttachRequest("41dceaf0-6a10-42d6-8eee-f16f3c14988f", cwd));
    assertTrue(pty.argv().contains("--resume"));
    assertTrue(pty.argv().contains("41dceaf0-6a10-42d6-8eee-f16f3c14988f"));
    assertTrue(pty.argv().contains("-w"));
    assertFalse(pty.argv().contains("-p"));
    assertFalse(pty.argv().contains("--permission-mode"));
  }

  @Test
  void spawnWithModel(@TempDir Path dir) throws Exception {
    fakeBin(dir, "qodercli");
    QoderCliSubAgent agent = new QoderCliSubAgent(dir.toString());
    Path cwd = Path.of("/tmp/repo");
    WorkerTypes.SpawnSpec spawn =
        agent.spawn(new WorkerTypes.SpawnRequest("hello", cwd, null, "claude-sonnet-4"));
    assertTrue(spawn.argv().contains("-m"));
    assertEquals("claude-sonnet-4", spawn.argv().get(spawn.argv().indexOf("-m") + 1));
  }

  @Test
  void appendSystemPromptFlag(@TempDir Path dir) throws Exception {
    fakeBin(dir, "qodercli");
    QoderCliSubAgent agent =
        new QoderCliSubAgent(dir.toString(), "请始终使用中文回答。", true);
    Path cwd = Path.of("/tmp/repo");
    WorkerTypes.SpawnSpec spawn = agent.spawn(new WorkerTypes.SpawnRequest("hi", cwd));
    int idx = spawn.argv().indexOf("--append-system-prompt");
    assertTrue(idx >= 0, "缺少 --append-system-prompt");
    assertEquals("请始终使用中文回答。", spawn.argv().get(idx + 1));
  }

  @Test
  void chineseThinkingPrefixControlledByFlag(@TempDir Path dir) throws Exception {
    fakeBin(dir, "qodercli");
    Path cwd = Path.of("/tmp/repo");
    // 默认开：前缀存在
    WorkerTypes.SpawnSpec on =
        new QoderCliSubAgent(dir.toString()).spawn(new WorkerTypes.SpawnRequest("hi", cwd));
    assertTrue(on.argv().contains("请用中文思考并回答。\n\nhi"));
    // 关闭：不加前缀
    WorkerTypes.SpawnSpec off =
        new QoderCliSubAgent(dir.toString(), "", false)
            .spawn(new WorkerTypes.SpawnRequest("hi", cwd));
    assertTrue(off.argv().contains("hi"));
    assertFalse(off.argv().contains("请用中文思考并回答"));
  }

  @Test
  void spawnWithoutBinaryIsChinese() {
    QoderCliSubAgent agent = new QoderCliSubAgent("/none");
    WorkerException ex =
        assertThrows(WorkerException.class, () -> agent.spawn(new WorkerTypes.SpawnRequest("x", Path.of("."))));
    assertTrue(ex.getMessage().contains("未找到"));
  }

  static Path fakeBin(Path dir, String name) throws Exception {
    Path bin = dir.resolve(name);
    Files.writeString(bin, "#!/bin/sh\n");
    bin.toFile().setExecutable(true);
    return bin;
  }
}
