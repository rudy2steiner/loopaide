package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class QoderCliSubAgent implements SubAgent {
  private static final String CHINESE_THINKING = "请用中文思考并回答。";
  private final String pathEnv;
  private final boolean searchCommonDirs;
  private final String systemPrompt;
  private final boolean chineseThinking;

  public QoderCliSubAgent() {
    this(
        System.getenv("PATH"),
        true,
        System.getenv("QODER_SYSTEM_PROMPT"),
        !"0".equals(System.getenv("QODER_CHINESE_THINKING")));
  }

  public QoderCliSubAgent(String pathEnv) {
    this(pathEnv, false, "", true);
  }

  public QoderCliSubAgent(String pathEnv, String systemPrompt, boolean chineseThinking) {
    this(pathEnv, false, systemPrompt, chineseThinking);
  }

  private QoderCliSubAgent(String pathEnv, boolean searchCommonDirs, String systemPrompt, boolean chineseThinking) {
    this.pathEnv = pathEnv;
    this.searchCommonDirs = searchCommonDirs;
    this.systemPrompt = systemPrompt == null ? "" : systemPrompt.trim();
    this.chineseThinking = chineseThinking;
  }

  @Override
  public String kind() {
    return "qodercli";
  }

  @Override
  public Optional<WorkerTypes.Discovered> discover() {
    Optional<Path> bin = Which.find("qodercli", pathEnv);
    if (bin.isEmpty() && searchCommonDirs) {
      bin = findInCommonDirs("qodercli");
    }
    return bin.map(path -> new WorkerTypes.Discovered(kind(), path));
  }

  @Override
  public boolean selectableAsMain() {
    return true;
  }

  @Override
  public boolean selectableAsSub() {
    return true;
  }

  @Override
  public WorkerTypes.SpawnSpec spawn(WorkerTypes.SpawnRequest req) {
    return new WorkerTypes.SpawnSpec(
        printArgv(null, req.prompt(), req.cwd(), req.model()), req.cwd());
  }

  @Override
  public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
    return new WorkerTypes.SpawnSpec(
        printArgv(req.nativeSessionId(), req.prompt(), req.cwd(), req.model()), req.cwd());
  }

  @Override
  public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("--resume");
    argv.add(req.nativeSessionId());
    argv.add("-w");
    argv.add(req.cwd().toString());
    return new WorkerTypes.PtySpec(List.copyOf(argv), req.cwd());
  }

  @Override
  public boolean supportsPersistentSession() {
    return true;
  }

  @Override
  public PersistentSession createPersistentSession(WorkerTypes.PersistentSessionRequest req)
      throws IOException {
    return new QoderCliSession(persistentArgv(req.cwd(), req.model()), req.cwd());
  }

  @Override
  public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
    Optional<WorkerTypes.StreamEvent> parsed = Json.object(line).flatMap(this::parse);
    if (parsed.isPresent()) {
      return parsed;
    }
    return CliStderr.message(line)
        .map(msg -> new WorkerTypes.StreamEvent("cli.error", null, false, false, msg));
  }

  @Override
  public String formatWorkerId(String nativeSessionId) {
    return kind() + ":" + nativeSessionId;
  }

  @Override
  public Optional<String> parseNativeId(String workerId) {
    return WorkerIds.nativeId(kind(), workerId);
  }

  private Optional<WorkerTypes.StreamEvent> parse(JsonNode node) {
    String type = node.path("type").asText("");
    String subtype = node.path("subtype").asText("");
    if ("system".equals(type)) {
      if ("init".equals(subtype)) {
        return Optional.of(
            new WorkerTypes.StreamEvent("system.init", Json.field(node, "session_id"), false, false, null));
      }
      return Optional.empty();
    }
    if ("result".equals(type)) {
      boolean isError = node.path("is_error").asBoolean(false);
      boolean failSubtype = "fail".equals(subtype) || "error".equals(subtype) || "failure".equals(subtype);
      boolean terminalFailure = isError || failSubtype;
      boolean terminalSuccess = !terminalFailure;
      String name = subtype.isBlank() ? "result" : "result." + subtype;
      return Optional.of(
          new WorkerTypes.StreamEvent(
              name, Json.field(node, "session_id"), terminalSuccess, terminalFailure, Json.text(node.get("result"))));
    }
    if ("error".equals(type)) {
      String text = Json.text(node.get("message"));
      if (text == null) {
        text = Json.text(node.get("error"));
      }
      return Optional.of(
          new WorkerTypes.StreamEvent("error", Json.field(node, "session_id"), false, true, text));
    }
    return Optional.empty();
  }

  private List<String> printArgv(String resumeId, String prompt, Path cwd, String model) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("-p");
    argv.add("--output-format");
    argv.add("stream-json");
    argv.add("--include-partial-messages");
    argv.add("--permission-mode");
    argv.add("bypass_permissions");
    if (!systemPrompt.isBlank()) {
      argv.add("--append-system-prompt");
      argv.add(systemPrompt);
    }
    argv.add("-w");
    argv.add(cwd.toString());
    if (model != null && !model.isBlank()) {
      argv.add("-m");
      argv.add(model.trim());
    }
    if (resumeId != null && !resumeId.isBlank()) {
      argv.add("-r");
      argv.add(resumeId);
    }
    argv.add("--");
    argv.add(userPrompt(prompt));
    return List.copyOf(argv);
  }

  private List<String> persistentArgv(Path cwd, String model) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("-p");
    argv.add("--input-format");
    argv.add("stream-json");
    argv.add("--output-format");
    argv.add("stream-json");
    argv.add("--include-partial-messages");
    argv.add("--permission-mode");
    argv.add("bypass_permissions");
    if (!systemPrompt.isBlank()) {
      argv.add("--append-system-prompt");
      argv.add(systemPrompt);
    }
    argv.add("-w");
    argv.add(cwd.toString());
    if (model != null && !model.isBlank()) {
      argv.add("-m");
      argv.add(model.trim());
    }
    return List.copyOf(argv);
  }

  private String userPrompt(String prompt) {
    String base = prompt == null ? "" : prompt;
    if (base.isBlank() || !chineseThinking) {
      return base;
    }
    return CHINESE_THINKING + "\n\n" + base;
  }

  public List<Map<String, String>> models() {
    Optional<Path> bin = Which.find("qodercli", pathEnv);
    if (bin.isEmpty() && searchCommonDirs) {
      bin = findInCommonDirs("qodercli");
    }
    if (bin.isEmpty()) {
      return List.of();
    }
    try {
      Process proc = new ProcessBuilder(bin.get().toString(), "--list-models")
          .redirectErrorStream(true)
          .start();
      String out = new String(proc.getInputStream().readAllBytes());
      proc.waitFor();
      List<Map<String, String>> result = new ArrayList<>();
      boolean seenHeader = false;
      for (String line : out.split("\n")) {
        String name = line.trim();
        if (name.isEmpty()) continue;
        if (!seenHeader) {
          seenHeader = true;
          if ("MODEL".equalsIgnoreCase(name)) continue;
        }
        Map<String, String> entry = new java.util.LinkedHashMap<>();
        entry.put("id", name);
        entry.put("label", name);
        result.add(entry);
      }
      return result;
    } catch (Exception e) {
      return List.of();
    }
  }

  private static Optional<Path> findInCommonDirs(String name) {
    String home = System.getProperty("user.home");
    List<String> dirs = new ArrayList<>();
    if (home != null && !home.isBlank()) {
      dirs.add(Path.of(home, ".local", "bin").toString());
    }
    dirs.add("/usr/local/bin");
    dirs.add("/opt/homebrew/bin");
    dirs.add("/usr/bin");
    dirs.add("/bin");
    for (String dir : dirs) {
      Path candidate = Path.of(dir, name);
      if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
        return Optional.of(candidate.toAbsolutePath().normalize());
      }
    }
    return Optional.empty();
  }

  private Path requireBinary() {
    return discover()
        .map(WorkerTypes.Discovered::binary)
        .orElseThrow(() -> new WorkerException("未找到 Qoder CLI（qodercli），请先安装"));
  }
}
