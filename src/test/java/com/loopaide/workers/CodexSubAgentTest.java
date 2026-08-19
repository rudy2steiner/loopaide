package com.loopaide.workers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodexSubAgentTest {
  @Test
  void parseThreadStartedBindsId() {
    CodexSubAgent agent = new CodexSubAgent("/none");
    WorkerTypes.StreamEvent event =
        agent
            .parseLine(
                "{\"type\":\"thread.started\",\"thread_id\":\"0199a213-81c0-7800-8aa1-bbab2a035a53\"}")
            .orElseThrow();
    assertEquals("thread.started", event.type());
    assertEquals("0199a213-81c0-7800-8aa1-bbab2a035a53", event.nativeSessionId());
    assertEquals("codex:0199a213-81c0-7800-8aa1-bbab2a035a53", agent.formatWorkerId(event.nativeSessionId()));
  }

  @Test
  void parseTurnCompletedIsSuccess() {
    CodexSubAgent agent = new CodexSubAgent("/none");
    WorkerTypes.StreamEvent event = agent.parseLine("{\"type\":\"turn.completed\"}").orElseThrow();
    assertTrue(event.terminalSuccess());
    assertFalse(event.terminalFailure());
  }

  @Test
  void parseTurnFailedAndErrorAreFailure() {
    CodexSubAgent agent = new CodexSubAgent("/none");
    assertTrue(agent.parseLine("{\"type\":\"turn.failed\"}").orElseThrow().terminalFailure());
    assertTrue(agent.parseLine("{\"type\":\"error\",\"message\":\"boom\"}").orElseThrow().terminalFailure());
  }

  @Test
  void unknownTypeIsIgnored() {
    CodexSubAgent agent = new CodexSubAgent("/none");
    assertTrue(agent.parseLine("{\"type\":\"nope\"}").isEmpty());
  }

  @Test
  void discoverMissingBinaryIsEmpty() {
    assertTrue(new CodexSubAgent("/no/such/path").discover().isEmpty());
  }

  @Test
  void spawnResumeAttachFlags(@TempDir Path dir) throws Exception {
    Path bin = dir.resolve("codex");
    Files.writeString(bin, "#!/bin/sh\n");
    bin.toFile().setExecutable(true);
    CodexSubAgent agent = new CodexSubAgent(dir.toString());
    Path cwd = Path.of("/tmp/repo");

    WorkerTypes.SpawnSpec spawn = agent.spawn(new WorkerTypes.SpawnRequest("补登录测试", cwd));
    assertEquals(bin.toAbsolutePath().normalize().toString(), spawn.argv().getFirst());
    assertTrue(spawn.argv().contains("exec"));
    assertTrue(spawn.argv().contains("--json"));
    assertTrue(spawn.argv().contains("-C"));
    assertTrue(spawn.argv().contains("--skip-git-repo-check"));
    assertTrue(spawn.argv().contains("--"));
    assertTrue(spawn.argv().contains("--dangerously-bypass-approvals-and-sandbox"));

    WorkerTypes.SpawnSpec resume =
        agent.resume(new WorkerTypes.ResumeRequest("0199a213-81c0-7800-8aa1-bbab2a035a53", "继续", cwd));
    assertTrue(resume.argv().contains("resume"));
    assertTrue(resume.argv().contains("0199a213-81c0-7800-8aa1-bbab2a035a53"));
    assertTrue(resume.argv().contains("--json"));
    assertTrue(resume.argv().contains("--dangerously-bypass-approvals-and-sandbox"));

    WorkerTypes.PtySpec pty =
        agent.attachPty(new WorkerTypes.AttachRequest("0199a213-81c0-7800-8aa1-bbab2a035a53", cwd));
    assertTrue(pty.argv().contains("resume"));
    assertFalse(pty.argv().contains("--json"));
    assertFalse(pty.argv().contains("--dangerously-bypass-approvals-and-sandbox"));
  }
}
