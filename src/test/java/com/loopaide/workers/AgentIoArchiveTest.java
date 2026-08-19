package com.loopaide.workers;

import com.loopaide.store.FileStore;
import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentIoArchiveTest {
  @TempDir Path tmp;

  @Test
  void keyIsAgentIoWithoutSlashes() {
    assertEquals("agent-io", AgentIoArchive.KEY);
    assertTrue(AgentIoArchive.KEY.indexOf('/') < 0);
    assertTrue(AgentIoArchive.KEY.indexOf('\\') < 0);
  }

  @Test
  void parseSkipsBadLinesKeepsFileOrderAndFiltersTaskId() {
    List<String> lines =
        List.of(
            "{not json",
            "",
            AgentIoLog.input("r1", "loop-1", "main", "cursor", "plan", "s1", "cursor:s1", Path.of("/tmp"), "prompt-main"),
            AgentIoLog.input("r2", "loop-1", "t1", "codex", "agent", "s2", "codex:s2", Path.of("/tmp"), "prompt-t1"),
            AgentIoLog.output(
                "r1",
                "loop-1",
                "main",
                "cursor",
                "plan",
                "s1",
                "cursor:s1",
                Path.of("/tmp"),
                12L,
                0,
                "success",
                40L,
                "done"),
            "   ");

    List<Map<String, Object>> all = AgentIoArchive.parse(lines, null);
    assertEquals(3, all.size());
    assertEquals("r1", all.get(0).get("requestId"));
    assertEquals("r2", all.get(1).get("requestId"));
    assertEquals("agent.output", all.get(2).get("event"));

    List<Map<String, Object>> main = AgentIoArchive.parse(lines, "main");
    assertEquals(2, main.size());
    assertEquals("main", main.get(0).get("taskId"));
    assertEquals("main", main.get(1).get("taskId"));
    assertEquals("prompt-main", main.get(0).get("input"));

    List<Map<String, Object>> task = AgentIoArchive.parse(lines, "t1");
    assertEquals(1, task.size());
    assertEquals("t1", task.get(0).get("taskId"));
    assertEquals("prompt-t1", task.get(0).get("input"));
  }

  @Test
  void appendAndReadRoundTripThroughStore() {
    Store store = new FileStore(tmp);
    Loop loop = store.create("goal", "agent", "cursor", "/bin/agent", "cursor");
    String line =
        AgentIoLog.input(
            "req-1", loop.getId(), "main", "cursor", "plan", null, null, Path.of("/tmp/repo"), "expanded prompt");

    AgentIoArchive.append(store, loop.getId(), line);

    List<String> raw = AgentIoArchive.read(store, loop.getId());
    assertEquals(1, raw.size());
    assertTrue(raw.getFirst().contains("\"event\":\"agent.input\""));
    assertTrue(raw.getFirst().contains("expanded prompt"));
    assertEquals(List.of(line), store.readLog(loop.getId(), "agent-io"));
  }
}
