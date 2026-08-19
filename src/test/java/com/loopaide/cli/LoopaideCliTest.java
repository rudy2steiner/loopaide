package com.loopaide.cli;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopaideCliTest {
  private MockDaemon daemon;

  @AfterEach
  void tearDown() {
    if (daemon != null) {
      daemon.close();
    }
  }

  @Test
  void helpIsChineseAndExitsZero() {
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"--help"}));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("用法"));
    assertTrue(cap.out.contains("plan"));
    assertTrue(cap.out.contains("apply"));
    assertTrue(cap.out.contains("stop"));
    assertTrue(cap.out.contains("attach"));
  }

  @Test
  void unknownCommandIsChineseAndNonZero() {
    daemon = MockDaemon.start();
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"foo"}, runtime(daemon)));
    assertTrue(cap.code != 0);
    assertTrue(cap.err.contains("未知命令：foo"));
    assertTrue(cap.err.contains("用法"));
  }

  @Test
  void emptyListTellsUserToPlan() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("loopaide plan \"<goal>\""));
    assertFalse(cap.out.contains("尚未实现终端转发"));
  }

  @Test
  void lsMarksCurrentLoop() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"ls"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("补测试"));
    assertTrue(cap.out.contains("改文档"));
    assertTrue(cap.out.contains("* a"));
    assertFalse(cap.out.contains("尚未实现终端转发"));
  }

  @Test
  void bareChineseGoalPostsPlan() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = oneAgentJson();
    daemon.postResponse =
        """
        {"id":"a","goal":"补测试","status":"running","mainAgent":"codex","tasks":[]}
        """;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"补测试"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("已自动选择"));
    Posted plan = daemon.findPost("/api/plan");
    assertTrue(plan.body.contains("补测试"));
    assertTrue(plan.body.contains("\"new\":false") || plan.body.contains("\"new\": false"));
    assertTrue(plan.body.contains("codex"));
  }

  @Test
  void planMainAndNewFlags() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    daemon.agentsJson = twoAgentsJson();
    daemon.postResponse =
        """
        {"id":"c","goal":"新目标","status":"running","mainAgent":"cursor","tasks":[]}
        """;
    Captured cap =
        capture(() -> LoopaideCli.run(new String[] {"plan", "--main", "cursor", "--new", "新目标"}, runtime(daemon)));
    assertEquals(0, cap.code);
    Posted plan = daemon.findPost("/api/plan");
    assertTrue(plan.body.contains("新目标"));
    assertTrue(plan.body.contains("\"new\":true") || plan.body.contains("\"new\": true"));
    assertTrue(plan.body.contains("cursor"));
  }

  @Test
  void planAutoSelectsSingleAgent() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = oneAgentJson();
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"plan", "补测试"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("已自动选择主 agent：codex"));
  }

  @Test
  void planOnExistingLoopDoesNotRequireMain() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    daemon.agentsJson = twoAgentsJson();
    CliRuntime rt = runtime(daemon);
    rt.tty = false;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"plan", "继续"}, rt));
    assertEquals(0, cap.code);
    Posted plan = daemon.findPost("/api/plan");
    assertTrue(plan.body.contains("继续"));
    assertFalse(plan.body.contains("\"main\""));
  }

  @Test
  void planMultipleAgentsNonTtyRequiresMain() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = twoAgentsJson();
    CliRuntime rt = runtime(daemon);
    rt.tty = false;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"plan", "x"}, rt));
    assertTrue(cap.code != 0);
    assertTrue(cap.err.contains("--main"));
  }

  @Test
  void planMultipleAgentsTtyNumberedPrompt() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = twoAgentsJson();
    CliRuntime rt = runtime(daemon);
    rt.tty = true;
    rt.readLine = () -> "2";
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"plan", "补测试"}, rt));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("请选择主 agent"));
    Posted plan = daemon.findPost("/api/plan");
    assertTrue(plan.body.contains("codex"));
  }

  @Test
  void planExplicitUnsupportedMainThrows() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = twoAgentsJson();
    CliRuntime rt = runtime(daemon);
    Captured cap =
        capture(() -> LoopaideCli.run(new String[] {"plan", "--main", "foo", "x"}, rt));
    assertTrue(cap.code != 0);
    assertTrue(cap.err.contains("只支持"));
  }

  @Test
  void planExplicitValidButAgentUnavailableThrows() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson =
        """
        {"agents":[{"kind":"cursor","bin":"/usr/bin/agent","available":false,"selectableAsMain":true}]}
        """;
    CliRuntime rt = runtime(daemon);
    Captured cap =
        capture(() -> LoopaideCli.run(new String[] {"plan", "--main", "cursor", "x"}, rt));
    assertTrue(cap.code != 0);
    assertTrue(cap.err.contains("未发现"));
    assertTrue(cap.err.contains("cursor"));
  }

  @Test
  void loopIdUsesThenAttachGone() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    daemon.attachGone = true;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"b"}, runtime(daemon)));
    assertTrue(cap.code != 0);
    assertTrue(daemon.findPost("/api/attach").body.contains("main"));
    assertTrue(cap.err.contains("Chat UI") || cap.err.contains("接手"));
    assertTrue(cap.out.contains("已切换到 loop b"));
    assertFalse(cap.out.contains("尚未实现终端转发"));
  }

  @Test
  void statusPrintsGoalTasksAndWorkers() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {
          "currentLoopId":"a",
          "loops":[{
            "id":"a","goal":"补测试","status":"running","mainAgent":"cursor",
            "mainControl":"harness","mainWorkerId":"cursor:s1",
            "tasks":[{"id":"t1","title":"写测试","status":"running","assignee":"codex","workerId":"codex:abc","lastEvent":"item.started"}]
          }],
          "workers":{"cursor":[{"id":"cursor:s1"}],"codex":[{"id":"codex:abc"}]}
        }
        """;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"status"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("补测试"));
    assertTrue(cap.out.contains("cursor"));
    assertTrue(cap.out.contains("t1"));
    assertTrue(cap.out.contains("codex:abc"));
  }

  @Test
  void statusPrintsChineseGapsWhenUnapplied() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {
          "currentLoopId":"a",
          "loops":[{
            "id":"a","goal":"补测试","status":"running","mainAgent":"cursor",
            "applyReady":false,
            "gaps":[{"code":"missing_criteria","message":"缺少成功标准，请在 spec.md 至少写一条"}]
          }],
          "workers":{}
        }
        """;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"status"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("缺少成功标准"));
  }

  @Test
  void agentsParsesDaemonSubAgentsSnapshot() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson =
        """
        {"subAgents":[
          {"kind":"cursor","discovered":true,"binary":"/usr/bin/agent","selectableAsMain":true,"selectableAsSub":true},
          {"kind":"codex","discovered":false,"binary":"","selectableAsMain":true,"selectableAsSub":true}
        ],"mainAgents":[]}
        """;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"plan", "补测试"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("已自动选择主 agent：cursor"));
    Posted plan = daemon.findPost("/api/plan");
    assertTrue(plan.body.contains("cursor"));
  }

  @Test
  void agentsWorksWithoutLoop() {
    daemon = MockDaemon.start();
    daemon.stateJson =
        """
        {"currentLoopId":"","loops":[],"workers":{}}
        """;
    daemon.agentsJson = twoAgentsJson();
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"agents"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("cursor"));
    assertTrue(cap.out.contains("codex"));
  }

  @Test
  void subcommandsPostExpectedPaths() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    CliRuntime rt = runtime(daemon);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"tick"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"continue", "t1", "接着改"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"add", "补登录测试"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"assign", "t1", "cursor"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"bind", "t1", "cursor:x"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"done", "t1"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"fail", "t1"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"kick", "t1"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"main", "codex"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"use", "b"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"archive", "a"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"open", "t1", "src/A.java"}, rt)).code);
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"attach", "t1"}, rt)).code);
    assertTrue(daemon.posted.stream().anyMatch(p -> p.path.equals("/api/tick")));
    assertTrue(daemon.findPost("/api/continue").body.contains("接着改"));
    assertTrue(daemon.findPost("/api/add").body.contains("补登录测试"));
    assertTrue(daemon.findPost("/api/open").body.contains("src/A.java"));
    assertTrue(daemon.findPost("/api/attach").body.contains("t1"));
    assertEquals(0, capture(() -> LoopaideCli.run(new String[] {"apply"}, rt)).code);
    assertTrue(daemon.posted.stream().anyMatch(p -> p.path.equals("/api/apply")));
  }

  @Test
  void diffPrintsChanges() {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    daemon.changesJson = "{\"diff\":\"diff --git a/A.java b/A.java\"}";
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"diff", "t1"}, runtime(daemon)));
    assertEquals(0, cap.code);
    assertTrue(cap.out.contains("diff --git"));
    assertTrue(daemon.lastChangesQuery.contains("t1"));
  }

  @Test
  void watchPrintsOnceWhenUnchanged(@TempDir Path ignored) {
    daemon = MockDaemon.start();
    daemon.stateJson = twoLoopsState();
    CliRuntime rt = runtime(daemon);
    rt.watchMaxTicks = 2;
    rt.watchIntervalMs = 0;
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"watch"}, rt));
    assertEquals(0, cap.code);
    int count = countOccurrences(cap.out, "目标：补测试");
    assertEquals(1, count);
    assertTrue(daemon.posted.stream().anyMatch(p -> p.path.equals("/api/watch")));
  }

  @Test
  void stopKillsPid(@TempDir Path home) throws Exception {
    Process sleep = new ProcessBuilder("sleep", "60").redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start();
    try {
      Files.writeString(home.resolve("loopaide.pid"), Long.toString(sleep.pid()));
      CliRuntime rt = new CliRuntime();
      rt.autoStartDaemon = false;
      rt.loopHome = home;
      Captured cap = capture(() -> LoopaideCli.run(new String[] {"stop"}, rt));
      assertEquals(0, cap.code);
      sleep.waitFor();
      assertFalse(sleep.isAlive());
      assertTrue(cap.out.contains("已停止 daemon"));
    } finally {
      sleep.destroyForcibly();
    }
  }

  @Test
  void startsDaemonWhenProbeFailsThenLists() throws Exception {
    daemon = MockDaemon.createUnstarted();
    AtomicBoolean started = new AtomicBoolean();
    CliRuntime rt = runtime(daemon);
    rt.autoStartDaemon = true;
    rt.daemonWaitTries = 40;
    rt.daemonWaitMs = 25;
    rt.startDaemon =
        cmd -> {
          assertTrue(cmd.contains("--daemon"));
          started.set(true);
          daemon.server.start();
        };
    Captured cap = capture(() -> LoopaideCli.run(new String[] {"ls"}, rt));
    assertEquals(0, cap.code);
    assertTrue(started.get());
    assertTrue(cap.out.contains("loopaide plan \"<goal>\"") || cap.out.contains("id"));
  }

  private static CliRuntime runtime(MockDaemon daemon) {
    CliRuntime rt = new CliRuntime();
    rt.baseUri = daemon.uri();
    rt.autoStartDaemon = false;
    rt.tty = false;
    return rt;
  }

  private static String twoLoopsState() {
    return """
        {
          "currentLoopId":"a",
          "loops":[
            {"id":"a","goal":"补测试","status":"running","mainAgent":"cursor","current":true},
            {"id":"b","goal":"改文档","status":"running","mainAgent":"codex"}
          ],
          "workers":{"cursor":[],"codex":[]}
        }
        """;
  }

  private static String oneAgentJson() {
    return """
        {"agents":[{"kind":"codex","bin":"/usr/bin/codex","available":true,"selectableAsMain":true}]}
        """;
  }

  private static String twoAgentsJson() {
    return """
        {"agents":[
          {"kind":"cursor","bin":"/usr/bin/agent","available":true,"selectableAsMain":true},
          {"kind":"codex","bin":"/usr/bin/codex","available":true,"selectableAsMain":true}
        ]}
        """;
  }

  private static int countOccurrences(String hay, String needle) {
    int n = 0;
    int from = 0;
    while (true) {
      int i = hay.indexOf(needle, from);
      if (i < 0) {
        return n;
      }
      n++;
      from = i + needle.length();
    }
  }

  private static Captured capture(IntTask task) {
    PrintStream out = System.out;
    PrintStream err = System.err;
    ByteArrayOutputStream bout = new ByteArrayOutputStream();
    ByteArrayOutputStream berr = new ByteArrayOutputStream();
    System.setOut(new PrintStream(bout, true, StandardCharsets.UTF_8));
    System.setErr(new PrintStream(berr, true, StandardCharsets.UTF_8));
    try {
      int code = task.run();
      return new Captured(code, bout.toString(StandardCharsets.UTF_8), berr.toString(StandardCharsets.UTF_8));
    } finally {
      System.setOut(out);
      System.setErr(err);
    }
  }

  @FunctionalInterface
  private interface IntTask {
    int run();
  }

  private record Captured(int code, String out, String err) {}

  private record Posted(String path, String body) {}

  private static final class MockDaemon implements AutoCloseable {
    final HttpServer server;
    volatile String stateJson = "{\"currentLoopId\":\"\",\"loops\":[],\"workers\":{}}";
    volatile String agentsJson = "{\"agents\":[]}";
    volatile String changesJson = "{\"diff\":\"\"}";
    volatile String postResponse = "{\"ok\":true}";
    volatile boolean attachGone = false;
    volatile String lastChangesQuery = "";
    final List<Posted> posted = new CopyOnWriteArrayList<>();

    private MockDaemon(HttpServer server) {
      this.server = server;
      server.createContext("/", this::handle);
    }

    static MockDaemon start() {
      try {
        MockDaemon d = createUnstarted();
        d.server.start();
        return d;
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    static MockDaemon createUnstarted() throws IOException {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      return new MockDaemon(server);
    }

    URI uri() {
      return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    Posted findPost(String path) {
      for (Posted p : posted) {
        if (p.path.equals(path)) {
          return p;
        }
      }
      throw new AssertionError("missing POST " + path + " in " + posted);
    }

    private void handle(HttpExchange ex) throws IOException {
      String path = ex.getRequestURI().getPath();
      String method = ex.getRequestMethod();
      byte[] req = ex.getRequestBody().readAllBytes();
      if ("POST".equals(method)) {
        posted.add(new Posted(path, new String(req, StandardCharsets.UTF_8)));
        if (attachGone && "/api/attach".equals(path)) {
          reply(ex, 410, "{\"error\":\"已改为 Chat UI，不再提供终端接手\"}");
          return;
        }
        reply(ex, 200, postResponse);
        return;
      }
      if ("/api/state".equals(path)) {
        reply(ex, 200, stateJson);
        return;
      }
      if ("/api/agents".equals(path)) {
        reply(ex, 200, agentsJson);
        return;
      }
      if ("/api/changes".equals(path)) {
        lastChangesQuery = ex.getRequestURI().getRawQuery() == null ? "" : ex.getRequestURI().getRawQuery();
        reply(ex, 200, changesJson);
        return;
      }
      reply(ex, 404, "{\"error\":\"没有这个接口\"}");
    }

    private static void reply(HttpExchange ex, int code, String body) throws IOException {
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
      ex.sendResponseHeaders(code, bytes.length);
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
