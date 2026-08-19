package com.loopaide.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class DaemonClient {
  private static final Duration PROBE_TIMEOUT = Duration.ofMillis(800);
  private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);

  private final CliRuntime rt;
  private final HttpClient http;
  private final ObjectMapper mapper = new ObjectMapper();

  DaemonClient(CliRuntime rt) {
    this.rt = rt;
    this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  }

  URI base() {
    return rt.baseUri;
  }

  boolean probe() {
    try {
      HttpRequest req =
          HttpRequest.newBuilder(resolve("/api/state")).timeout(PROBE_TIMEOUT).GET().build();
      http.send(req, HttpResponse.BodyHandlers.discarding());
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  void ensureDaemon() {
    if (probe()) {
      return;
    }
    if (!rt.autoStartDaemon) {
      throw new CliException("无法连接 daemon " + base(), 1);
    }
    List<String> cmd = buildDaemonCommand();
    System.err.println("daemon 未运行，正在启动…");
    try {
      if (rt.startDaemon != null) {
        rt.startDaemon.accept(cmd);
      } else {
        startProcess(cmd);
      }
    } catch (Exception e) {
      throw new CliException("启动 daemon 失败：" + e.getMessage(), 1);
    }
    int tries = Math.max(1, rt.daemonWaitTries);
    long waitMs = Math.max(1L, rt.daemonWaitMs);
    for (int i = 0; i < tries; i++) {
      if (probe()) {
        return;
      }
      try {
        Thread.sleep(waitMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new CliException("启动 daemon 被中断", 1);
      }
    }
    throw new CliException("启动 daemon 超时，请检查 " + rt.loopHome.resolve("daemon.log"), 1);
  }

  List<String> buildDaemonCommand() {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    String cp = System.getProperty("java.class.path", "");
    if (!cp.contains(File.pathSeparator) && cp.endsWith(".jar")) {
      Path jar = Path.of(cp);
      if (Files.isRegularFile(jar)) {
        return List.of(java, "-jar", jar.toAbsolutePath().toString(), "--daemon");
      }
    }
    Path self = findSelfJar();
    if (self != null) {
      return List.of(java, "-jar", self.toAbsolutePath().toString(), "--daemon");
    }
    return List.of(java, "-cp", cp, "com.loopaide.LoopaideMain", "--daemon");
  }

  JsonNode get(String path) {
    return send("GET", path, null);
  }

  JsonNode post(String path, Map<String, Object> body) {
    return send("POST", path, body == null ? Map.of() : body);
  }

  String getRaw(String path) {
    HttpResponse<String> res = exchange("GET", path, null);
    return res.body() == null ? "" : res.body();
  }

  String changes(String taskId) {
    String path = "/api/changes";
    if (taskId != null && !taskId.isBlank()) {
      path = path + "?taskId=" + URLEncoder.encode(taskId, StandardCharsets.UTF_8);
    }
    HttpResponse<String> res = exchange("GET", path, null);
    String body = res.body() == null ? "" : res.body();
    JsonNode json = parseQuiet(body);
    if (json != null && json.has("diff")) {
      String diff = json.path("diff").asText("");
      String err = json.path("error").asText("");
      if (!err.isBlank()) {
        return err + (diff.isBlank() ? "" : "\n" + diff);
      }
      return diff.isBlank() ? body : diff;
    }
    return body;
  }

  int stop() {
    Path pidFile = rt.loopHome.resolve("loopaide.pid");
    if (!Files.isRegularFile(pidFile)) {
      System.out.println("daemon 未在运行");
      return 0;
    }
    long pid;
    try {
      String raw = Files.readString(pidFile, StandardCharsets.UTF_8).trim();
      String first = raw.split("\\R", 2)[0].trim().split("\\s+")[0];
      pid = Long.parseLong(first);
    } catch (Exception e) {
      throw new CliException("无法读取 " + pidFile, 1);
    }
    Optional<ProcessHandle> handle = ProcessHandle.of(pid);
    if (handle.isEmpty() || !handle.get().isAlive()) {
      System.out.println("daemon 未在运行");
      return 0;
    }
    ProcessHandle ph = handle.get();
    ph.destroy();
    for (int i = 0; i < 20 && ph.isAlive(); i++) {
      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    if (ph.isAlive()) {
      ph.destroyForcibly();
    }
    System.out.println("已停止 daemon（pid " + pid + "）");
    return 0;
  }

  private JsonNode send(String method, String path, Map<String, Object> body) {
    HttpResponse<String> res = exchange(method, path, body);
    String raw = res.body() == null ? "" : res.body();
    JsonNode json = parseQuiet(raw);
    if (json == null) {
      json = mapper.createObjectNode();
    }
    return json;
  }

  private HttpResponse<String> exchange(String method, String path, Map<String, Object> body) {
    try {
      HttpRequest.Builder b =
          HttpRequest.newBuilder(resolve(path)).timeout(REQUEST_TIMEOUT).header("Accept", "application/json");
      if ("POST".equals(method)) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (body != null) {
          for (Map.Entry<String, Object> e : body.entrySet()) {
            if (e.getValue() != null) {
              payload.put(e.getKey(), e.getValue());
            }
          }
        }
        String json = mapper.writeValueAsString(payload);
        b.header("Content-Type", "application/json; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
      } else {
        b.GET();
      }
      HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      int code = res.statusCode();
      if (code >= 400) {
        String raw = res.body() == null ? "" : res.body();
        JsonNode json = parseQuiet(raw);
        String err =
            json != null && json.has("error")
                ? json.get("error").asText()
                : (raw.isBlank() ? "HTTP " + code : raw);
        throw new CliException(err, 1);
      }
      return res;
    } catch (CliException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CliException("请求被中断", 1);
    } catch (Exception e) {
      throw new CliException("请求失败：" + e.getMessage(), 1);
    }
  }

  private URI resolve(String path) {
    String p = path.startsWith("/") ? path : "/" + path;
    String base = base().toString();
    if (base.endsWith("/")) {
      base = base.substring(0, base.length() - 1);
    }
    return URI.create(base + p);
  }

  private JsonNode parseQuiet(String raw) {
    if (raw == null || raw.isBlank()) {
      return mapper.createObjectNode();
    }
    try {
      return mapper.readTree(raw);
    } catch (Exception e) {
      return null;
    }
  }

  private void startProcess(List<String> cmd) throws IOException {
    Files.createDirectories(rt.loopHome);
    Path log = rt.loopHome.resolve("daemon.log");
    ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(cmd));
    pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
    pb.redirectError(ProcessBuilder.Redirect.appendTo(log.toFile()));
    // DISCARD is an output-only redirect in Java; use the platform null device
    // for stdin instead of passing DISCARD to redirectInput (which throws).
    pb.redirectInput(ProcessBuilder.Redirect.from(new File(nullDevice())));
    pb.start();
  }

  private static String nullDevice() {
    return System.getProperty("os.name", "").toLowerCase().contains("win") ? "NUL" : "/dev/null";
  }

  private static Path findSelfJar() {
    try {
      var src = com.loopaide.LoopaideMain.class.getProtectionDomain().getCodeSource();
      if (src == null || src.getLocation() == null) {
        return null;
      }
      URL url = src.getLocation();
      String u = url.toString();
      if (u.startsWith("jar:")) {
        int bang = u.indexOf('!');
        String inner = bang < 0 ? u.substring(4) : u.substring(4, bang);
        Path p = Path.of(URI.create(inner));
        return Files.isRegularFile(p) ? p : null;
      }
      Path p = Path.of(url.toURI());
      if (p.toString().endsWith(".jar") && Files.isRegularFile(p)) {
        return p;
      }
      return null;
    } catch (Exception e) {
      return null;
    }
  }
}
