package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class CodexSubAgent implements SubAgent {
  private final String pathEnv;
  private final CodexClientManager clientManager;

  public CodexSubAgent() {
    this(System.getenv("PATH"), null);
  }

  public CodexSubAgent(String pathEnv) {
    this(pathEnv, null);
  }

  public CodexSubAgent(CodexClientManager clientManager) {
    this(System.getenv("PATH"), clientManager);
  }

  CodexSubAgent(String pathEnv, CodexClientManager clientManager) {
    this.pathEnv = pathEnv;
    this.clientManager = clientManager;
  }

  @Override
  public String kind() {
    return "codex";
  }

  @Override
  public Optional<WorkerTypes.Discovered> discover() {
    return Which.find("codex", pathEnv).map(bin -> new WorkerTypes.Discovered(kind(), bin));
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
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("exec");
    argv.add("--skip-git-repo-check");
    argv.add("--json");
    argv.add("--dangerously-bypass-approvals-and-sandbox");
    argv.add("-C");
    argv.add(req.cwd().toString());
    argv.add("--");
    argv.add(req.prompt() == null ? "" : req.prompt());
    return new WorkerTypes.SpawnSpec(List.copyOf(argv), req.cwd());
  }

  @Override
  public WorkerTypes.SpawnSpec resume(WorkerTypes.ResumeRequest req) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("exec");
    argv.add("resume");
    argv.add(req.nativeSessionId());
    argv.add("--skip-git-repo-check");
    argv.add("--json");
    argv.add("--dangerously-bypass-approvals-and-sandbox");
    argv.add("--");
    argv.add(req.prompt() == null ? "" : req.prompt());
    return new WorkerTypes.SpawnSpec(List.copyOf(argv), req.cwd());
  }

  @Override
  public WorkerTypes.PtySpec attachPty(WorkerTypes.AttachRequest req) {
    List<String> argv = new ArrayList<>();
    argv.add(requireBinary().toString());
    argv.add("resume");
    argv.add(req.nativeSessionId());
    return new WorkerTypes.PtySpec(List.copyOf(argv), req.cwd());
  }

  @Override
  public boolean supportsPersistentSession() {
    return clientManager != null && clientManager.available();
  }

  @Override
  public PersistentSession createPersistentSession(WorkerTypes.PersistentSessionRequest req)
      throws java.io.IOException {
    if (clientManager == null) {
      throw new java.io.IOException("Codex app-server 未配置");
    }
    return clientManager.open(req);
  }

  @Override
  public Optional<WorkerTypes.StreamEvent> parseLine(String line) {
    return Json.object(line).flatMap(this::parse);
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
    String method = node.path("method").asText("");
    if (!method.isBlank()) {
      return parseAppServer(node, method);
    }
    String type = node.path("type").asText("");
    if ("thread.started".equals(type)) {
      String id = Json.field(node, "thread_id");
      if (id == null) {
        id = Json.field(node.path("thread"), "id");
      }
      return Optional.of(new WorkerTypes.StreamEvent(type, id, false, false, agentText(node)));
    }
    if ("turn.completed".equals(type)) {
      return Optional.of(new WorkerTypes.StreamEvent(type, Json.field(node, "thread_id"), true, false, agentText(node)));
    }
    if ("turn.failed".equals(type) || "error".equals(type)) {
      String text = agentText(node);
      if (text == null) {
        text = Json.field(node, "message");
      }
      return Optional.of(new WorkerTypes.StreamEvent(type, Json.field(node, "thread_id"), false, true, text));
    }
    if ("item.started".equals(type) || "item.completed".equals(type) || "item.updated".equals(type)) {
      return Optional.of(new WorkerTypes.StreamEvent(type, Json.field(node, "thread_id"), false, false, agentText(node)));
    }
    return Optional.empty();
  }

  private Optional<WorkerTypes.StreamEvent> parseAppServer(JsonNode node, String method) {
    JsonNode params = node.path("params");
    if (!params.isObject()) {
      return Optional.empty();
    }
    String threadId = firstId(params, "threadId", "thread");
    if ("thread/started".equals(method)) {
      return Optional.of(new WorkerTypes.StreamEvent(method, threadId, false, false, null));
    }
    if ("turn/completed".equals(method)) {
      return Optional.of(new WorkerTypes.StreamEvent(method, threadId, true, false, null));
    }
    if ("turn/failed".equals(method)) {
      return Optional.of(new WorkerTypes.StreamEvent(method, threadId, false, false, errorText(params)));
    }
    if ("error".equals(method)) {
      return Optional.of(new WorkerTypes.StreamEvent(method, threadId, false, false, errorText(params)));
    }
    if ("item/started".equals(method) || "item/completed".equals(method)) {
      return Optional.of(new WorkerTypes.StreamEvent(method, threadId, false, false, agentText(params)));
    }
    if ("item/agentMessage/delta".equals(method)
        || "item/reasoning/summaryTextDelta".equals(method)
        || "item/reasoning/textDelta".equals(method)) {
      return Optional.of(
          new WorkerTypes.StreamEvent(method, threadId, false, false, Json.text(params.get("delta"))));
    }
    return Optional.empty();
  }

  private static String firstId(JsonNode params, String flatField, String nestedField) {
    String id = Json.field(params, flatField);
    return id == null ? Json.field(params.path(nestedField), "id") : id;
  }

  private static String errorText(JsonNode params) {
    String text = Json.field(params.path("error"), "message");
    if (text == null) {
      text = Json.field(params.path("turn").path("error"), "message");
    }
    return text == null ? agentText(params) : text;
  }

  private static String agentText(JsonNode node) {
    String direct = Json.text(node.get("text"));
    if (direct != null && !direct.isBlank()) {
      return direct;
    }
    JsonNode item = node.get("item");
    if (item != null && item.isObject()) {
      String itemText = Json.text(item.get("text"));
      if (itemText != null && !itemText.isBlank()) {
        return itemText;
      }
    }
    return Json.text(node.get("result"));
  }

  private Path requireBinary() {
    return discover()
        .map(WorkerTypes.Discovered::binary)
        .orElseThrow(() -> new WorkerException("未找到 Codex CLI（codex），请先安装"));
  }
}
