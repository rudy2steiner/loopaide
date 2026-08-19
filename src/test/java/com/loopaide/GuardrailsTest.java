package com.loopaide;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardrailsTest {
  @Test
  void mainSourcesStayLocalAndCliOnly() throws IOException {
    String joined = readMainJava();
    assertFalse(joined.contains("0.0.0.0"));
    assertFalse(joined.contains("hooks.json"));
    assertFalse(joined.contains("Agent.create"));
    assertFalse(joined.contains("agent-transcripts"));
    assertFalse(joined.contains("~/.cursor/chats"));
    assertFalse(joined.contains(".codex/sessions"));
  }

  @Test
  void orchestratorDoesNotNameKinds() throws IOException {
    Path dir = Path.of("src/main/java/com/loopaide/orchestrator");
    try (Stream<Path> walk = Files.walk(dir)) {
      String joined =
          walk.filter(p -> p.toString().endsWith(".java"))
              .map(GuardrailsTest::read)
              .reduce("", (a, b) -> a + b);
      assertFalse(joined.contains("\"cursor\""));
      assertFalse(joined.contains("\"codex\""));
      assertTrue(joined.contains("LoopService"));
    }
  }

  @Test
  void mainSubagentSpecUsesDirectMarkdownProtocol() throws IOException {
    String spec =
        Files.readString(
            Path.of("openspec/changes/mvp/specs/main-subagent-orchestration/spec.md"));

    for (String artifact :
        new String[] {
          "goal.md",
          "spec.md",
          "design.md",
          "tasks.md",
          "verify.md",
          "decisions.md",
          "exit.md"
        }) {
      assertTrue(spec.contains("`" + artifact + "`"), artifact);
    }
    assertTrue(spec.contains("normal user-facing text"));
    assertTrue(spec.contains("daemon MUST exclusively own"));
    assertTrue(spec.contains("MUST NOT write business code itself"));
    assertTrue(spec.contains("MUST NOT refuse as out of scope"));
    assertFalse(spec.contains("The JSON contract MUST include"));
    assertFalse(spec.contains("harness MUST write `tasks[]`"));
  }

  private static String readMainJava() throws IOException {
    try (Stream<Path> walk = Files.walk(Path.of("src/main/java"))) {
      return walk.filter(p -> p.toString().endsWith(".java"))
          .map(GuardrailsTest::read)
          .reduce("", (a, b) -> a + b);
    }
  }

  private static String read(Path path) {
    try {
      return Files.readString(path);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }
}
