package com.loopaide.e2e;

import com.loopaide.store.FileStore;
import com.loopaide.store.Store;
import com.loopaide.workers.CodexSubAgent;
import com.loopaide.workers.CursorSubAgent;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live harness tests against PATH {@code agent}/{@code codex}. Isolated {@code LOOP_HOME}.
 *
 * <ol>
 *   <li>Discovery — both CLIs visible, no model call.</li>
 *   <li>plan --main cursor — real Cursor main session, JSON tasks, never bind mainWorkerId.</li>
 *   <li>plan --new --main codex — same for Codex, separate loop.</li>
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "server.address=127.0.0.1")
@Import(LiveHarnessIT.TempHome.class)
class LiveHarnessIT {
  static final Path HOME = Path.of("target", "loopaide-e2e-live");

  static final String PLAN_GOAL =
      """
      这是 loopaide 端到端冒烟。只输出监督 JSON，禁止调用任何工具、禁止改文件。
      原样输出下面这个对象（可以包在 ```json 围栏里），不要改字段：
      {"goal":"e2e-smoke","tasks":[{"id":"t1","title":"冒烟文档","assignee":"cursor","prompt":"","dependsOn":[]}],"continues":[],"notes":"e2e"}
      """;

  @Autowired TestRestTemplate http;

  public static boolean cursorAvailable() {
    return new CursorSubAgent().discover().isPresent();
  }

  public static boolean codexAvailable() {
    return new CodexSubAgent().discover().isPresent();
  }

  @Test
  void localCursorAndCodexAreDiscovered() {
    JsonNode body = http.getForObject("/api/agents", JsonNode.class);
    assertTrue(findAgent(body, "subAgents", "cursor").path("discovered").asBoolean());
    assertTrue(findAgent(body, "subAgents", "codex").path("discovered").asBoolean());
    assertTrue(findAgent(body, "mainAgents", "cli-cursor").path("discovered").asBoolean());
    assertTrue(findAgent(body, "mainAgents", "cli-codex").path("discovered").asBoolean());
  }

  @Test
  @EnabledIf("cursorAvailable")
  @Timeout(value = 6, unit = java.util.concurrent.TimeUnit.MINUTES)
  void planWithCursorMainDoesNotBindMainSessionToTasks() {
    JsonNode loop = plan(PLAN_GOAL, "cursor", true);
    assertPlan(loop, "cursor", "cli-cursor");
  }

  @Test
  @EnabledIf("codexAvailable")
  @Timeout(value = 6, unit = java.util.concurrent.TimeUnit.MINUTES)
  void planWithCodexMainUsesOwnSession() {
    JsonNode loop = plan(PLAN_GOAL.replace("\"assignee\":\"cursor\"", "\"assignee\":\"codex\""), "codex", true);
    assertPlan(loop, "codex", "cli-codex");
  }

  private void assertPlan(JsonNode loop, String main, String mainKind) {
    assertEquals(main, loop.path("mainAgent").asText(), loop.toString());
    assertEquals(mainKind, loop.path("mainKind").asText(), loop.toString());
    String loopId = loop.path("id").asText();
    String mainId = loop.path("mainWorkerId").asText();
    assertTrue(mainId.startsWith(main + ":"), mainId);
    assertFalse(mainId.equals(main + ":" + loopId), "mainWorkerId 不能伪造为 loop id: " + mainId);
    assertFalse(loop.path("tasks").isEmpty(), "主 agent 应拆出至少一条任务: " + loop);
    for (JsonNode task : loop.path("tasks")) {
      assertFalse(mainId.equals(task.path("workerId").asText("")), "任务不能占用主 session");
    }
  }

  @Test
  @EnabledIf("cursorAvailable")
  @Timeout(value = 6, unit = java.util.concurrent.TimeUnit.MINUTES)
  void planKicksCursorTaskUntilDone() throws Exception {
    String goal =
        """
        这是 loopaide kick 冒烟。只输出监督 JSON，禁止调用任何工具、禁止改文件。
        原样输出下面这个对象（可以包在 ```json 围栏里），不要改字段：
        {"goal":"e2e-kick","tasks":[{"id":"t1","title":"冒烟","assignee":"cursor","prompt":"只输出 ok。禁止调用任何工具、禁止改任何文件。","dependsOn":[]}],"continues":[],"notes":"kick"}
        """;
    JsonNode loop = plan(goal, "cursor", true);
    assertPlan(loop, "cursor", "cli-cursor");
    JsonNode t1 = loop.path("tasks").get(0);
    String workerId = t1.path("workerId").asText("");
    assertFalse(workerId.isBlank(), "kick 后应绑定 workerId: " + loop);
    assertFalse(loop.path("mainWorkerId").asText().equals(workerId), "任务不能占用主 session");
    String loopId = loop.path("id").asText();
    for (int i = 0; i < 90; i++) {
      http.postForEntity("/api/watch", new HttpEntity<>(Map.of(), jsonHeaders()), JsonNode.class);
      JsonNode state = http.getForObject("/api/state", JsonNode.class);
      JsonNode found = findLoop(state, loopId);
      JsonNode task = found.path("tasks").get(0);
      String status = task.path("status").asText();
      if ("done".equals(status)) {
        return;
      }
      if ("failed".equals(status)) {
        throw new AssertionError("任务失败: " + task + "\n" + dumpLogs());
      }
      Thread.sleep(2000);
    }
    throw new AssertionError("等待任务完成超时: " + dumpLogs());
  }

  private static HttpHeaders jsonHeaders() {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    return headers;
  }

  private JsonNode plan(String goal, String main, boolean newLoop) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("goal", goal);
    body.put("main", main);
    body.put("new", newLoop);
    ResponseEntity<JsonNode> res = http.postForEntity("/api/plan", new HttpEntity<>(body, headers), JsonNode.class);
    if (res.getStatusCode().isError()) {
      throw new AssertionError("plan 失败: " + res.getStatusCode() + " " + res.getBody() + "\n" + dumpLogs());
    }
    assertTrue(res.getStatusCode().is2xxSuccessful());
    return res.getBody();
  }

  private static String dumpLogs() {
    if (!Files.isDirectory(HOME)) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    try (Stream<Path> walk = Files.walk(HOME)) {
      walk.filter(p -> p.getFileName().toString().endsWith(".ndjson"))
          .forEach(
              p -> {
                sb.append(p).append('\n');
                try {
                  sb.append(Files.readString(p)).append('\n');
                } catch (IOException e) {
                  sb.append(e.getMessage()).append('\n');
                }
              });
    } catch (IOException e) {
      return e.getMessage();
    }
    return sb.toString();
  }

  private static JsonNode findAgent(JsonNode body, String array, String kind) {
    for (JsonNode row : body.path(array)) {
      if (kind.equals(row.path("kind").asText())) {
        return row;
      }
    }
    throw new AssertionError("找不到 " + array + " kind=" + kind + ": " + body);
  }

  private static JsonNode findLoop(JsonNode state, String loopId) {
    for (JsonNode row : state.path("loops")) {
      if (loopId.equals(row.path("id").asText())) {
        return row;
      }
    }
    throw new AssertionError("找不到 loop " + loopId + ": " + state);
  }

  @TestConfiguration
  static class TempHome {
    @Bean
    @Primary
    Store testStore() {
      return new FileStore(HOME);
    }
  }
}
