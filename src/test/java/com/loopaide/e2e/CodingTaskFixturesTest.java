package com.loopaide.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodingTaskFixturesTest {
  @Test
  void publicBenchmarkSamplesAreLoadable() throws Exception {
    try (InputStream in = getClass().getResourceAsStream("/coding-tasks/tasks.json")) {
      JsonNode root = new ObjectMapper().readTree(in);
      JsonNode tasks = root.path("tasks");
      assertEquals(4, tasks.size());
      Set<String> ids = Set.of("HumanEval/2", "HumanEval/0", "Java/2", "Java/0");
      for (JsonNode task : tasks) {
        String id = task.path("id").asText();
        assertTrue(ids.contains(id), id);
        assertFalse(task.path("chat").asText().isBlank());
        assertFalse(task.path("test").asText().isBlank());
        assertFalse(task.path("chat").asText().contains(task.path("canonical_solution").asText().strip()));
      }
    }
  }
}
