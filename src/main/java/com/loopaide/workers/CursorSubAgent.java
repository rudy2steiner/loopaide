package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class CursorSubAgent implements SubAgent {
  private final String pathEnv;

  public CursorSubAgent() {
    this(System.getenv("PATH"));
  }

  public CursorSubAgent(String pathEnv) {
    this.pathEnv = pathEnv;
  }

  @Override
  public String kind() {
    return "cursor";
  }

  @Override
  public Optional<WorkerTypes.Discovered> discover() {
    return Which.find("agent", pathEnv)
        .or(() -> Which.find("cursor-agent", pathEnv))
        .map(bin -> new WorkerTypes.Discovered(kind(), bin));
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
        printArgv(null, req.prompt(), req.cwd(), req.cliMode(), req.model()), req.cwd());
  }

  @Override
  public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
    return new WorkerTypes.SpawnSpec(
        printArgv(req.nativeSessionId(), req.prompt(), req.cwd(), req.cliMode(), req.model()),
        req.cwd());
  }

  @Override
  public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("--resume=" + req.nativeSessionId());
    argv.add("--trust");
    argv.add("--workspace");
    argv.add(req.cwd().toString());
    return new WorkerTypes.PtySpec(List.copyOf(argv), req.cwd());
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
      if (!"init".equals(subtype)) {
        return Optional.empty();
      }
      return Optional.of(new WorkerTypes.StreamEvent("system.init", Json.field(node, "session_id"), false, false, null));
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
    if ("tool_call".equals(type)) {
      String name = subtype.isBlank() ? "tool_call" : "tool_call." + subtype;
      return Optional.of(new WorkerTypes.StreamEvent(name, Json.field(node, "session_id"), false, false, null));
    }
    return Optional.empty();
  }

  private List<String> printArgv(String resumeId, String prompt, Path cwd, String cliMode, String model) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("-p");
    argv.add("--trust");
    String mode = cliMode == null ? "" : cliMode.trim().toLowerCase(Locale.ROOT);
    if ("ask".equals(mode) || "plan".equals(mode)) {
      argv.add("--mode");
      argv.add(mode);
    } else {
      argv.add("--force");
    }
    argv.add("--approve-mcps");
    argv.add("--workspace");
    argv.add(cwd.toString());
    if (model != null && !model.isBlank()) {
      argv.add("--model");
      argv.add(model.trim());
    }
    if (resumeId != null && !resumeId.isBlank()) {
      argv.add("--resume=" + resumeId);
    }
    argv.add("--output-format");
    argv.add("stream-json");
    argv.add("--stream-partial-output");
    argv.add("--");
    argv.add(prompt == null ? "" : prompt);
    return List.copyOf(argv);
  }

  public List<Map<String, String>> models() {
    Path bin = requireBinary();
    try {
      Process proc = new ProcessBuilder(bin.toString(), "models")
          .redirectErrorStream(true)
          .start();
      String out = new String(proc.getInputStream().readAllBytes());
      proc.waitFor();
      List<Map<String, String>> result = new ArrayList<>();
      for (String line : out.split("\n")) {
        int dash = line.indexOf(" - ");
        if (dash < 0) continue;
        String id = line.substring(0, dash).trim();
        String label = line.substring(dash + 3).trim();
        if (id.isEmpty() || label.isEmpty()) continue;
        Map<String, String> entry = new java.util.LinkedHashMap<>();
        entry.put("id", id);
        entry.put("label", label);
        result.add(entry);
      }
      return result;
    } catch (Exception e) {
      throw new WorkerException("cursor-agent models 失败: " + e.getMessage());
    }
  }

  private Path requireBinary() {
    return discover()
        .map(WorkerTypes.Discovered::binary)
        .orElseThrow(() -> new WorkerException("未找到 Cursor Agent CLI（agent 或 cursor-agent），请先安装"));
  }
}
