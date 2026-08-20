package com.loopaide.daemon;

import com.loopaide.orchestrator.LoopService;
import com.loopaide.orchestrator.LoopStatus;
import com.loopaide.orchestrator.SpecNotReadyException;
import com.loopaide.orchestrator.SpecStatus;
import com.loopaide.session.SessionChatRunner;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionSnapshot;
import com.loopaide.session.SessionStore;
import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Store;
import com.loopaide.store.Task;
import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.MainAgent;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.SkillCatalog;
import com.loopaide.workers.SkillPrompt;
import com.loopaide.workers.StreamReader;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.UnknownKindException;
import com.loopaide.workers.WorkerTypes;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@RestController
public class ApiController {
  private static final List<String> TURN_ARTIFACTS =
      List.of(
          LoopArtifacts.GOAL,
          LoopArtifacts.SPEC,
          LoopArtifacts.DESIGN,
          LoopArtifacts.TASKS,
          LoopArtifacts.VERIFY,
          LoopArtifacts.DECISIONS,
          LoopArtifacts.EXIT);
  private static final ExecutorService SSE_EXEC =
      Executors.newCachedThreadPool(
          r -> {
            Thread t = new Thread(r, "loopaide-sse");
            t.setDaemon(true);
            return t;
          });

  private final Store store;
  private final SessionStore sessions;
  private final SubAgentRegistry subs;
  private final MainAgentRegistry mains;
  private final PtyHub ptyHub;
  private final CursorOpener opener;
  private final ObjectMapper mapper;
  private LoopService loops;
  private StreamReader streamReader;
  private SessionChatRunner sessionRunner;
  private NativeDirectoryPicker directoryPicker;

  public ApiController(
      Store store,
      SessionStore sessions,
      SubAgentRegistry subs,
      MainAgentRegistry mains,
      PtyHub ptyHub,
      CursorOpener opener,
      ObjectMapper mapper) {
    this.store = store;
    this.sessions = sessions;
    this.subs = subs;
    this.mains = mains;
    this.ptyHub = ptyHub;
    this.opener = opener;
    this.mapper = mapper;
  }

  @Autowired(required = false)
  public void setLoopService(LoopService loops) {
    this.loops = loops;
  }

  @Autowired(required = false)
  public void setStreamReader(StreamReader streamReader) {
    this.streamReader = streamReader;
  }

  @Autowired(required = false)
  public void setSessionChatRunner(SessionChatRunner sessionRunner) {
    this.sessionRunner = sessionRunner;
  }

  @Autowired(required = false)
  public void setDirectoryPicker(NativeDirectoryPicker directoryPicker) {
    this.directoryPicker = directoryPicker;
  }

  @GetMapping("/api/state")
  public Map<String, Object> state() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("currentLoopId", store.currentId().orElse(""));
    List<Map<String, Object>> loopsJson = new ArrayList<>();
    Map<String, List<Map<String, Object>>> workers = new LinkedHashMap<>();
    workers.put("cursor", new ArrayList<>());
    workers.put("codex", new ArrayList<>());
    for (Loop loop : store.listLoops()) {
      Map<String, Object> row = mapper.convertValue(loop, new TypeReference<>() {});
      row.put("mainPtyLive", ptyHub.isLive(loop.getMainWorkerId()));
      row.put("currentStage", LoopStatus.currentStage(loop));
      row.put("round", loop.getRound());
      SpecStatus spec = specOf(loop);
      row.put("applyReady", spec.applyReady());
      row.put("gaps", spec.gaps());
      LoopArtifacts arts = store.artifacts(loop.getId());
      Optional<String> triggerAt = arts == null ? Optional.empty() : arts.triggerAt();
      row.put("triggered", triggerAt.isPresent());
      triggerAt.ifPresent(at -> row.put("triggerAt", at));
      loopsJson.add(row);
      addWorker(workers, loop, "main", null, loop.getMainWorkerId());
      for (Task task : loop.getTasks()) {
        addWorker(workers, loop, "task", task.getId(), task.getWorkerId());
      }
    }
    body.put("loops", loopsJson);
    body.put("workers", workers);
    overlayActivity(loopsJson, workers);
    return body;
  }

  @GetMapping("/api/agents")
  public Map<String, Object> agents() {
    List<Map<String, Object>> subAgents = new ArrayList<>();
    for (SubAgent agent : subs.all()) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("kind", agent.kind());
      Optional<WorkerTypes.Discovered> d = agent.discover();
      row.put("discovered", d.isPresent());
      row.put("binary", d.map(x -> x.binary().toString()).orElse(""));
      row.put("selectableAsMain", agent.selectableAsMain());
      row.put("selectableAsSub", agent.selectableAsSub());
      subAgents.add(row);
    }
    List<Map<String, Object>> mainAgents = new ArrayList<>();
    for (MainAgent agent : mains.all()) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("kind", agent.kind());
      Optional<WorkerTypes.Discovered> d = agent.discover();
      row.put("discovered", d.isPresent());
      row.put("binary", d.map(x -> x.binary().toString()).orElse(""));
      row.put("supportsPty", agent.supportsPty());
      mainAgents.add(row);
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("subAgents", subAgents);
    body.put("mainAgents", mainAgents);
    return body;
  }

  @GetMapping("/api/directories")
  public Map<String, Object> directories(
      @RequestParam(value = "path", required = false) String path) {
    return DirectoryBrowse.list(path);
  }

  @PostMapping("/api/directories/pick")
  public Map<String, Object> pickDirectory(@RequestBody Map<String, Object> body) {
    if (directoryPicker == null) throw new ApiException(501, "原生目录选择器不可用");
    NativeDirectoryPicker.PickResult result = directoryPicker.pick(str(body, "path"));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("path", result.path());
    out.put("cancelled", result.cancelled());
    return out;
  }

  @GetMapping("/api/models")
  public Map<String, Object> models(
      @RequestParam(value = "kind", required = false) String kind) {
    Map<String, Object> body = new LinkedHashMap<>();
    List<SubAgent> agents;
    if (kind != null && !kind.isBlank()) {
      agents = subs.find(kind).map(List::of).orElse(List.of());
    } else {
      agents = subs.all();
    }
    List<Map<String, Object>> models = new ArrayList<>();
    for (SubAgent agent : agents) {
      for (Map<String, String> entry : agent.models()) {
        Map<String, Object> row = new LinkedHashMap<>(entry);
        row.put("kind", agent.kind());
        models.add(row);
      }
    }
    body.put("models", models);
    return body;
  }

  @GetMapping("/api/skills")
  public Map<String, Object> skills(
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "cwd", required = false) String cwd,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "workerId", required = false) String workerId,
      @RequestParam(value = "kind", required = false) String kind) {
    Path resolvedCwd = resolveWorkspaceCwd(loopId, taskId, cwd, sessionId, workerId);
    String resolvedKind = resolveSkillKind(loopId, taskId, kind, sessionId, workerId);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("skills", newCatalog().list(resolvedKind, resolvedCwd));
    return body;
  }

  @GetMapping("/api/changes")
  public Map<String, Object> changes(
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "path", required = false) String path,
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "cwd", required = false) String cwd,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "workerId", required = false) String workerId) {
    Path resolvedCwd = resolveWorkspaceCwd(loopId, taskId, cwd, sessionId, workerId);
    if (path != null && !path.isBlank()) {
      return GitChanges.file(resolvedCwd, path);
    }
    return GitChanges.inspect(resolvedCwd);
  }

  @GetMapping("/api/files/search")
  public Map<String, Object> searchFiles(
      @RequestParam(value = "q", required = false) String query,
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "cwd", required = false) String cwd,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "workerId", required = false) String workerId) {
    return WorkspaceBrowse.search(
        resolveWorkspaceCwd(loopId, taskId, cwd, sessionId, workerId), query);
  }

  @GetMapping("/api/files")
  public Map<String, Object> files(
      @RequestParam(value = "path", required = false) String path,
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "cwd", required = false) String cwd,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "workerId", required = false) String workerId) {
    return WorkspaceBrowse.list(
        resolveWorkspaceCwd(loopId, taskId, cwd, sessionId, workerId), path);
  }

  @GetMapping("/api/file")
  public Map<String, Object> file(
      @RequestParam(value = "path", required = false) String path,
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "cwd", required = false) String cwd,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "workerId", required = false) String workerId) {
    return WorkspaceBrowse.read(
        resolveWorkspaceCwd(loopId, taskId, cwd, sessionId, workerId), path);
  }

  @PostMapping("/api/file")
  public Map<String, Object> mutateFile(@RequestBody(required = false) Map<String, Object> body) {
    Path cwd =
        resolveWorkspaceCwd(
            str(body, "loopId"),
            str(body, "taskId"),
            str(body, "cwd"),
            str(body, "sessionId"),
            str(body, "workerId"));
    return WorkspaceBrowse.mutate(
        cwd,
        str(body, "op"),
        str(body, "path"),
        str(body, "to"),
        str(body, "text"));
  }

  @GetMapping("/api/logs")
  public Map<String, Object> logs(
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "target", required = false) String target,
      @RequestParam(value = "workerId", required = false) String workerId,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "replay", defaultValue = "true") boolean replay) {
    if (!isLoopLogs(loopId, taskId, target)) {
      String ref = firstPresent(workerId, sessionId);
      if (ref != null) {
        return sessionLogs(ref);
      }
    }
    Loop loop = loopByIdOrCurrent(loopId);
    String key = workerKey(loop, taskId, target);
    Transcript snapshot = transcript(loop, key);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("loopId", loop.getId());
    body.put("workerKey", key);
    body.put("events", snapshot.events());
    body.put("activity", snapshot.activity());
    return body;
  }

  @GetMapping(value = "/api/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter logsStream(
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "taskId", required = false) String taskId,
      @RequestParam(value = "target", required = false) String target,
      @RequestParam(value = "workerId", required = false) String workerId,
      @RequestParam(value = "sessionId", required = false) String sessionId,
      @RequestParam(value = "replay", defaultValue = "true") boolean replay) {
    if (!isLoopLogs(loopId, taskId, target)) {
      String ref = firstPresent(workerId, sessionId);
      if (ref != null) {
        return sessionLogsStream(ref, replay);
      }
    }
    Loop loop = loopByIdOrCurrent(loopId);
    String key = workerKey(loop, taskId, target);
    SseEmitter emitter = new SseEmitter(0L);
    Transcript snapshot = transcript(loop, key);
    AutoCloseable sub = attachDisplay(emitter, loop.getId(), key, !"main".equals(key));
    emitter.onCompletion(() -> closeQuietly(sub));
    emitter.onTimeout(() -> closeQuietly(sub));
    emitter.onError(e -> closeQuietly(sub));
    SSE_EXEC.execute(
        () -> {
          try {
            replayEvents(emitter, snapshot.events());
            emitter.send(SseEmitter.event().name("activity").data(snapshot.activity()));
          } catch (Exception e) {
            sendSseError(emitter, e);
            closeQuietly(sub);
          }
        });
    return emitter;
  }

  @PostMapping("/api/plan")
  public Loop plan(@RequestBody(required = false) Map<String, Object> body) {
    String goal = str(body, "goal");
    if (goal == null) {
      throw new ApiException(400, "请提供 goal");
    }
    boolean create = bool(body, "new");
    if (!create) {
      store.currentId().flatMap(store::get).ifPresent(ApiController::refuseIfMainHuman);
      return call(() -> requireLoops().plan(goal, false, str(body, "main")));
    }
    String name = require(str(body, "name"), "请提供 Loop name");
    String workspace = require(str(body, "workspace", "cwd"), "请选择工作区");
    String main = require(str(body, "main"), "请选择主 agent");
    return call(() -> requireLoops().plan(name, goal, workspace, true, main));
  }

  @PostMapping("/api/tick")
  public Loop tick(@RequestBody(required = false) Map<String, Object> body) {
    Loop loop = loopOf(body);
    refuseIfMainHuman(loop);
    return call(() -> requireLoops().tick(loop.getId()));
  }

  @PostMapping("/api/continue")
  public Loop continueTask(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    String prompt = str(body, "prompt", "text", "message");
    if (prompt == null) {
      throw new ApiException(400, "请提供 prompt");
    }
    Loop loop = loopOf(body);
    Task existing = task(loop, taskId);
    if ("human".equals(existing.getControl())) {
      throw new ApiException(409, "任务正在接手中，请先 detach");
    }
    String agentText =
        call(() -> expandSkills(existing.getAssignee(), PtyHub.cwdOf(existing), prompt, body).agentText());
    return call(
        () ->
            requireLoops()
                .continueTask(loop.getId(), taskId, agentText, str(body, "mode"), str(body, "model")));
  }

  @PostMapping("/api/main")
  public Loop main(@RequestBody(required = false) Map<String, Object> body) {
    String kind = require(str(body, "kind", "main"), "请提供 kind");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().setMain(loop.getId(), kind));
  }

  @PostMapping("/api/add")
  public Loop add(@RequestBody(required = false) Map<String, Object> body) {
    String title = require(str(body, "title"), "请提供 title");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().addTask(loop.getId(), title, str(body, "assignee")));
  }

  @PostMapping("/api/assign")
  public Loop assign(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    String assignee = require(str(body, "assignee", "kind"), "请提供 assignee");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().assign(loop.getId(), taskId, assignee));
  }

  @PostMapping("/api/bind")
  public Loop bind(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    String workerId = require(str(body, "workerId"), "请提供 workerId");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().bind(loop.getId(), taskId, workerId));
  }

  @PostMapping("/api/done")
  public Loop done(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().done(loop.getId(), taskId));
  }

  @PostMapping("/api/fail")
  public Loop fail(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().fail(loop.getId(), taskId));
  }

  @PostMapping("/api/kick")
  public Loop kick(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    Loop loop = loopOf(body);
    return call(() -> requireLoops().kick(loop.getId(), taskId));
  }

  @PostMapping("/api/apply")
  public Loop apply(@RequestBody(required = false) Map<String, Object> body) {
    Loop loop = loopOf(body);
    try {
      return requireLoops().apply(loop.getId());
    } catch (SpecNotReadyException e) {
      throw new ApiException(400, e.getMessage(), e.specStatus().gaps());
    } catch (IllegalArgumentException | UnknownKindException e) {
      throw new ApiException(400, e.getMessage());
    }
  }

  @GetMapping("/api/spec/status")
  public SpecStatus specStatus(@RequestParam(value = "loopId", required = false) String loopId) {
    Loop loop =
        loopId != null && !loopId.isBlank()
            ? store.get(loopId).orElseThrow(() -> new ApiException(404, "找不到 loop " + loopId))
            : currentLoop();
    try {
      return requireLoops().specStatus(loop.getId());
    } catch (ApiException e) {
      throw e;
    } catch (IllegalArgumentException | UnknownKindException e) {
      throw new ApiException(400, e.getMessage());
    }
  }

  @PostMapping("/api/stage/advance")
  public Loop stageAdvance(@RequestBody(required = false) Map<String, Object> body) {
    Loop loop = loopOf(body);
    String stage = str(body, "stage", "id", "stageId");
    return call(() -> requireLoops().stageAdvance(loop.getId(), stage));
  }

  @GetMapping("/api/stage/artifact")
  public Map<String, String> stageArtifactGet(
      @RequestParam(value = "name", required = false) String name,
      @RequestParam(value = "loopId", required = false) String loopId) {
    Loop loop =
        loopId != null && !loopId.isBlank()
            ? store.get(loopId).orElseThrow(() -> new ApiException(404, "找不到 loop " + loopId))
            : currentLoop();
    String artifact = require(name, "请提供产物名");
    LoopArtifacts arts = store.artifacts(loop.getId());
    if (arts == null) {
      throw new ApiException(404, "找不到产物目录");
    }
    Map<String, String> body = new LinkedHashMap<>();
    body.put("name", artifact);
    body.put("text", arts.read(artifact).orElse(""));
    return body;
  }

  @PostMapping("/api/stage/artifact")
  public Loop stageArtifact(@RequestBody(required = false) Map<String, Object> body) {
    Loop loop = loopOf(body);
    String name = require(str(body, "name", "file", "artifact"), "请提供产物名");
    String text = body == null || body.get("text") == null ? "" : body.get("text").toString();
    return call(() -> requireLoops().writeArtifact(loop.getId(), name, text));
  }

  @PostMapping("/api/stop")
  public Object stopTask(@RequestBody(required = false) Map<String, Object> body) {
    if (isSessionStop(body)) {
      String workerId = require(str(body, "workerId"), "请提供 workerId");
      requireSessionRunner().stop(workerId);
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("workerId", workerId);
      out.put("stopped", true);
      return out;
    }
    Loop loop = loopOf(body);
    String taskId = str(body, "taskId");
    String target = str(body, "target");
    if (taskId == null || taskId.isBlank()) {
      if (target != null && !target.isBlank() && !"main".equals(target)) {
        throw new ApiException(400, "请提供 taskId 或 target=main");
      }
      return call(() -> requireLoops().stopMain(loop.getId()));
    }
    return call(() -> requireLoops().stop(loop.getId(), taskId));
  }

  @PostMapping("/api/watch")
  public Map<String, Object> watch() {
    call(
        () -> {
          requireLoops().watchOnce();
          return null;
        });
    return state();
  }

  @PostMapping(value = "/api/chat", produces = MediaType.APPLICATION_JSON_VALUE)
  public Map<String, Object> chat(@RequestBody(required = false) Map<String, Object> body) {
    if (isSessionChat(body)) {
      SessionChatRunner.TurnResult result = sessionTurn(body, null);
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("assistantText", result.assistantText());
      out.put("workerId", result.workerId());
      out.put("files", List.of());
      out.put("gaps", List.of());
      return out;
    }
    ChatReply reply = chatOnce(body);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("assistantText", reply.text());
    out.put("files", reply.artifactPaths());
    out.put("gaps", reply.gaps());
    store.currentId().flatMap(store::get).ifPresent(loop -> out.put("loop", loop));
    return out;
  }

  @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter chatSse(@RequestBody(required = false) Map<String, Object> body) {
    require(str(body, "message", "text", "prompt"), "请提供消息");
    if (isSessionChat(body)) {
      return sessionChatSse(body);
    }
    SseEmitter emitter = new SseEmitter(180_000L);
    String loopId = str(body, "loopId", "id");
    if (loopId == null) {
      loopId = store.currentId().orElse(null);
    }
    AutoCloseable sub = attachDisplay(emitter, loopId, "main", false);
    emitter.onCompletion(() -> closeQuietly(sub));
    emitter.onTimeout(() -> closeQuietly(sub));
    emitter.onError(e -> closeQuietly(sub));
    SSE_EXEC.execute(
        () -> {
          try {
            ChatReply reply = chatOnce(body);
            for (String path : reply.artifactPaths()) {
              sendArtifactCard(emitter, path);
            }
            if (!reply.text().isBlank()) {
              emitter.send(SseEmitter.event().name("assistant").data(reply.text()));
            }
            emitter.complete();
          } catch (Exception e) {
            sendSseError(emitter, e);
            closeQuietly(sub);
          }
        });
    return emitter;
  }

  @PostMapping("/api/attach")
  public Map<String, Object> attach(@RequestBody(required = false) Map<String, Object> body) {
    throw new ApiException(410, "已改为 Chat UI，不再提供终端接手");
  }

  @PostMapping("/api/detach")
  public Map<String, Object> detach(@RequestBody(required = false) Map<String, Object> body) {
    PtyHub.AttachTarget at = ptyHub.resolve(str(body, "loopId", "id"), str(body, "target"), str(body, "taskId"));
    ptyHub.markHarness(at.loopId(), at.taskId());
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("workerId", at.workerId());
    out.put("live", ptyHub.isLive(at.workerId()));
    out.put("detached", true);
    return out;
  }

  @PostMapping("/api/use")
  public Loop use(@RequestBody(required = false) Map<String, Object> body) {
    String id = require(str(body, "loopId", "id"), "请提供 loopId");
    return call(() -> requireLoops().use(id));
  }

  @PostMapping("/api/archive")
  public Map<String, String> archive(@RequestBody(required = false) Map<String, Object> body) {
    String id = require(str(body, "loopId", "id"), "请提供 loopId");
    call(
        () -> {
          requireLoops().archive(id);
          return null;
        });
    return Map.of("archived", id);
  }

  @PostMapping("/api/open")
  public Map<String, String> open(@RequestBody(required = false) Map<String, Object> body) {
    String taskId = require(str(body, "taskId"), "请提供 taskId");
    Loop loop = loopOf(body);
    Task task = task(loop, taskId);
    Path cwd = PtyHub.cwdOf(task);
    Integer line = integer(body, "line");
    opener.open(cwd, str(body, "path", "file"), line);
    Map<String, String> out = new LinkedHashMap<>();
    out.put("opened", cwd.toString());
    String path = str(body, "path", "file");
    if (path != null) {
      out.put("path", path);
    }
    return out;
  }

  private ChatReply chatOnce(Map<String, Object> body) {
    if (isSessionChat(body)) {
      SessionChatRunner.TurnResult result = sessionTurn(body, null);
      return new ChatReply(result.assistantText(), List.of(), List.of());
    }
    String message = require(str(body, "message", "text", "prompt"), "请提供消息");
    if (!present(str(body, "loopId", "id")) && store.currentId().isEmpty() && store.listLoops().isEmpty()) {
      String assistantText =
          call(() -> requireLoops().planAndReply(message, false, str(body, "main")));
      return new ChatReply(assistantText == null ? "" : assistantText, List.of(), List.of());
    }
    Loop loop = loopOf(body);
    refuseIfMainHuman(loop);
    SkillPrompt.Result expanded =
        call(() -> expandSkills(kindOf(loop), PtyHub.cwdOf(loop), message, body));
    try {
      store.appendChat(
          loop.getId(),
          mapper.writeValueAsString(
              Map.of("role", "user", "text", expanded.historyText(), "at", Instant.now().toString())));
    } catch (Exception ignored) {
    }
    Map<String, String> before = artifactSnapshot(loop.getId());
    String assistantText =
        call(() ->
            requireLoops()
                .chat(loop.getId(), expanded.agentText(), str(body, "mode"), str(body, "model")));
    if (assistantText == null) {
      throw new ApiException(500, "主 agent 无返回");
    }
    List<String> changed = changedArtifactPaths(loop.getId(), before);
    List<SpecStatus.Gap> gaps = specOf(loop).gaps();
    try {
      for (String path : changed) {
        store.appendChat(
            loop.getId(),
            mapper.writeValueAsString(
                Map.of(
                    "role", "tool", "tool", "Write", "path", path, "text", path,
                    "at", Instant.now().toString())));
      }
      if (!assistantText.isBlank()) {
        store.appendChat(
            loop.getId(),
            mapper.writeValueAsString(
                Map.of("role", "assistant", "text", assistantText, "at", Instant.now().toString())));
      }
    } catch (Exception ignored) {
    }
    return new ChatReply(assistantText, changed, gaps);
  }

  private void addWorker(
      Map<String, List<Map<String, Object>>> workers, Loop loop, String role, String taskId, String workerId) {
    if (workerId == null || workerId.isBlank()) {
      return;
    }
    String kind = workerId.contains(":") ? workerId.substring(0, workerId.indexOf(':')) : workerId;
    List<Map<String, Object>> bucket = workers.computeIfAbsent(kind, k -> new ArrayList<>());
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", workerId);
    row.put("loopId", loop.getId());
    row.put("role", role);
    if (taskId != null) {
      row.put("taskId", taskId);
    }
    row.put("live", ptyHub.isLive(workerId));
    bucket.add(row);
  }

  @SuppressWarnings("unchecked")
  private void overlayActivity(
      List<Map<String, Object>> loopsJson, Map<String, List<Map<String, Object>>> workers) {
    for (Map<String, Object> row : loopsJson) {
      Object id = row.get("id");
      if (id == null) {
        continue;
      }
      String loopId = id.toString();
      row.put("activity", LogTranscript.activity(store.readLog(loopId, "main")));
      Object tasksObj = row.get("tasks");
      if (tasksObj instanceof List<?> tasks) {
        for (Object item : tasks) {
          if (!(item instanceof Map<?, ?> raw)) {
            continue;
          }
          Map<String, Object> task = (Map<String, Object>) raw;
          Object taskId = task.get("id");
          if (taskId != null) {
            task.put("activity", LogTranscript.activity(store.readLog(loopId, taskId.toString())));
          }
        }
      }
    }
    for (List<Map<String, Object>> bucket : workers.values()) {
      for (Map<String, Object> row : bucket) {
        Object loopId = row.get("loopId");
        if (loopId == null) {
          continue;
        }
        String key = "main".equals(row.get("role")) ? "main" : String.valueOf(row.get("taskId"));
        if (key == null || "null".equals(key)) {
          continue;
        }
        row.put("activity", LogTranscript.activity(store.readLog(loopId.toString(), key)));
      }
    }
  }

  private String workerKey(Loop loop, String taskId, String target) {
    if (taskId != null && !taskId.isBlank()) {
      task(loop, taskId);
      return taskId;
    }
    if (target == null || target.isBlank() || "main".equals(target)) {
      return "main";
    }
    throw new ApiException(400, "请提供 taskId 或 target=main");
  }

  private AutoCloseable attachDisplay(
      SseEmitter emitter, String loopId, String workerKey, boolean includeAssistant) {
    if (streamReader == null || loopId == null || loopId.isBlank() || workerKey == null) {
      return () -> {};
    }
    return streamReader.onDisplay(
        (lid, key, event) -> {
          if (!loopId.equals(lid) || !workerKey.equals(key)) {
            return;
          }
          persistMainAsk(lid, key, event);
          sendDisplay(emitter, event, includeAssistant);
        });
  }

  private Transcript transcript(Loop loop, String key) {
    if ("main".equals(key)) {
      List<String> chat = orEmpty(store.readChat(loop.getId()));
      List<String> ndjson = orEmpty(store.readLog(loop.getId(), "main"));
      String activity = LogTranscript.activity(ndjson);
      if (activity == null || activity.isBlank()) {
        activity = LogTranscript.activity(chat);
      }
      return new Transcript(LogTranscript.mainEvents(chat, ndjson), activity == null ? "" : activity);
    }
    List<String> lines = orEmpty(store.readLog(loop.getId(), key));
    return new Transcript(LogTranscript.events(lines), LogTranscript.activity(lines));
  }

  private static List<String> orEmpty(List<String> lines) {
    return lines == null ? List.of() : lines;
  }

  private void persistMainAsk(String loopId, String workerKey, ChatDisplayEvent event) {
    if (!"main".equals(workerKey) || loopId == null || loopId.isBlank() || event == null) {
      return;
    }
    String tool = event.tool();
    if (tool == null || !tool.toLowerCase().contains("askquestion")) {
      return;
    }
    try {
      Map<String, Object> card = new LinkedHashMap<>(event.toCard());
      card.put("role", "tool");
      Object text = card.get("text");
      if (text == null || text.toString().isBlank()) {
        String fallback = event.text();
        if (fallback == null || fallback.isBlank()) {
          fallback = event.activity();
        }
        if (fallback == null || fallback.isBlank()) {
          fallback = "提问";
        }
        card.put("text", fallback);
      }
      card.putIfAbsent("at", Instant.now().toString());
      store.appendChat(loopId, mapper.writeValueAsString(card));
    } catch (Exception ignored) {
    }
  }

  private void replayEvents(SseEmitter emitter, List<Map<String, Object>> events) throws Exception {
    for (Map<String, Object> event : events) {
      Object role = event.get("role");
      if ("assistant".equals(role)) {
        emitter.send(SseEmitter.event().name("delta").data(mapper.writeValueAsString(event)));
      } else if ("tool".equals(role)) {
        emitter.send(SseEmitter.event().name("tool").data(mapper.writeValueAsString(event)));
      } else if ("user".equals(role) || "result".equals(role)) {
        emitter.send(SseEmitter.event().name(role.toString()).data(mapper.writeValueAsString(event)));
      }
    }
  }

  private void sendDisplay(SseEmitter emitter, ChatDisplayEvent event, boolean includeAssistant) {
    try {
      if (!includeAssistant && isInternalPromptEvent(event)) {
        return;
      }
      if ("activity".equals(event.type())) {
        String text = event.text();
        if (text != null && !text.isBlank()) {
          emitter.send(SseEmitter.event().name("activity").data(text));
        }
        return;
      }
      if ("user".equals(event.type())) {
        emitter.send(SseEmitter.event().name("user").data(displayJson(event, "user")));
        return;
      }
      if ("assistant".equals(event.type())) {
        if (includeAssistant) {
          emitter.send(SseEmitter.event().name("delta").data(displayJson(event, "assistant")));
        }
        return;
      }
      if ("thinking".equals(event.type())) {
        emitter.send(SseEmitter.event().name("thinking").data(displayJson(event, "thinking")));
        return;
      }
      if (event.type() != null && event.type().startsWith("tool")) {
        Map<String, Object> card = new LinkedHashMap<>(event.toCard());
        card.put("role", "tool");
        emitter.send(SseEmitter.event().name("tool").data(mapper.writeValueAsString(card)));
        String activity = event.activity();
        if (activity != null && !activity.isBlank()) {
          emitter.send(SseEmitter.event().name("activity").data(activity));
        }
      }
    } catch (Exception e) {
      sendSseError(emitter, e);
    }
  }

  private String displayJson(ChatDisplayEvent event, String role) throws Exception {
    Map<String, Object> payload = new LinkedHashMap<>(event.toCard());
    payload.put("role", role);
    if (event.text() != null && !event.text().isBlank()) {
      payload.put("text", event.text());
    }
    return mapper.writeValueAsString(payload);
  }

  private static boolean isInternalPromptEvent(ChatDisplayEvent event) {
    String path = event.path();
    if (path == null || path.isBlank()) {
      return false;
    }
    String normalized = path.replace('\\', '/');
    return normalized.startsWith("src/main/resources/prompts/")
        || normalized.contains("/src/main/resources/prompts/")
        || normalized.startsWith("target/classes/prompts/")
        || normalized.contains("/target/classes/prompts/");
  }

  private Map<String, String> artifactSnapshot(String loopId) {
    LoopArtifacts arts = store.artifacts(loopId);
    Map<String, String> snapshot = new LinkedHashMap<>();
    if (arts == null) {
      return snapshot;
    }
    for (String name : TURN_ARTIFACTS) {
      snapshot.put(name, arts.read(name).orElse(""));
    }
    return snapshot;
  }

  private List<String> changedArtifactPaths(String loopId, Map<String, String> before) {
    LoopArtifacts arts = store.artifacts(loopId);
    if (arts == null) {
      return List.of();
    }
    List<String> paths = new ArrayList<>();
    for (String name : TURN_ARTIFACTS) {
      String after = arts.read(name).orElse("");
      if (!after.equals(before.getOrDefault(name, ""))) {
        paths.add("loopspec/loops/" + loopId + "/" + name);
      }
    }
    return List.copyOf(paths);
  }

  private void sendArtifactCard(SseEmitter emitter, String path) throws Exception {
    emitter.send(
        SseEmitter.event()
            .name("tool")
            .data(
                mapper.writeValueAsString(
                    Map.of(
                        "type", "tool.completed",
                        "callId", "artifact:" + path,
                        "tool", "Write",
                        "path", path,
                        "activity", "Writing " + path))));
  }

  private record Transcript(List<Map<String, Object>> events, String activity) {}

  private record ChatReply(String text, List<String> artifactPaths, List<SpecStatus.Gap> gaps) {
    private ChatReply {
      if (text == null) {
        text = "";
      }
      if (artifactPaths == null) {
        artifactPaths = List.of();
      }
      if (gaps == null) {
        gaps = List.of();
      }
    }
  }

  private void sendSseError(SseEmitter emitter, Exception e) {
    try {
      String msg = e.getMessage() == null ? "对话失败" : e.getMessage();
      emitter.send(SseEmitter.event().name("error").data(msg));
      emitter.complete();
    } catch (Exception ignored) {
      emitter.completeWithError(e);
    }
  }

  private static void closeQuietly(AutoCloseable closeable) {
    if (closeable == null) {
      return;
    }
    try {
      closeable.close();
    } catch (Exception ignored) {
    }
  }

  private LoopService requireLoops() {
    if (loops == null) {
      throw new ApiException(503, "编排服务尚未接线");
    }
    return loops;
  }

  private SessionChatRunner requireSessionRunner() {
    if (sessionRunner == null) {
      throw new ApiException(503, "会话服务尚未接线");
    }
    return sessionRunner;
  }

  private SessionChatRunner.TurnResult sessionTurn(
      Map<String, Object> body, Consumer<ChatDisplayEvent> live) {
    String message = require(str(body, "message", "text", "prompt"), "请提供消息");
    return call(
        () ->
            requireSessionRunner()
                .chat(
                    message,
                    str(body, "workerId"),
                    str(body, "kind"),
                    str(body, "cwd"),
                    str(body, "mode"),
                    str(body, "model"),
                    live,
                    str(body, "messageId")));
  }

  private SseEmitter sessionChatSse(Map<String, Object> body) {
    SseEmitter emitter = new SseEmitter(180_000L);
    SSE_EXEC.execute(
        () -> {
          try {
            sessionTurn(body, event -> sendDisplay(emitter, event, true));
            emitter.complete();
          } catch (Exception e) {
            sendSseError(emitter, e);
          }
        });
    return emitter;
  }

  private Map<String, Object> sessionLogs(String ref) {
    SessionSnapshot snap = sessions.get(ref);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("workerId", snap.workerId());
    body.put("events", snap.events());
    body.put("activity", snap.activity());
    return body;
  }

  private SseEmitter sessionLogsStream(String ref, boolean replay) {
    SseEmitter emitter = new SseEmitter(0L);
    SessionSnapshot snap = sessions.get(ref);
    AutoCloseable sub =
        sessionRunner == null
            ? () -> {}
            : sessionRunner.onDisplay(
                (wid, event) -> {
                  if (!sessionRunner.sameSession(wid, ref)) {
                    return;
                  }
                  sendDisplay(emitter, event, true);
                });
    emitter.onCompletion(() -> closeQuietly(sub));
    emitter.onTimeout(() -> closeQuietly(sub));
    emitter.onError(e -> closeQuietly(sub));
    SSE_EXEC.execute(
        () -> {
          try {
            if (replay) {
              replayEvents(emitter, snap.events());
            }
            emitter.send(
                SseEmitter.event()
                    .name("activity")
                    .data(snap.activity() == null ? "" : snap.activity()));
          } catch (Exception e) {
            sendSseError(emitter, e);
            closeQuietly(sub);
          }
        });
    return emitter;
  }

  private static boolean isSessionChat(Map<String, Object> body) {
    return !present(str(body, "loopId", "id"))
        && (present(str(body, "workerId")) || present(str(body, "kind")));
  }

  private static boolean isSessionStop(Map<String, Object> body) {
    return present(str(body, "workerId"))
        && !present(str(body, "loopId", "id"))
        && !present(str(body, "taskId"));
  }

  private static boolean isLoopLogs(String loopId, String taskId, String target) {
    return present(loopId) || present(taskId) || present(target);
  }

  private static String firstPresent(String a, String b) {
    return firstNonBlank(a, b);
  }

  private static boolean present(String s) {
    return s != null && !s.isBlank();
  }

  private <T> T call(java.util.function.Supplier<T> action) {
    try {
      return action.get();
    } catch (ApiException e) {
      throw e;
    } catch (SpecNotReadyException e) {
      throw new ApiException(400, e.getMessage(), e.specStatus().gaps());
    } catch (IllegalArgumentException | UnknownKindException e) {
      throw new ApiException(400, e.getMessage());
    } catch (IllegalStateException e) {
      throw new ApiException(409, e.getMessage());
    }
  }

  private SpecStatus specOf(Loop loop) {
    LoopArtifacts arts = store.artifacts(loop.getId());
    if (arts == null) {
      return new SpecStatus(false, List.of());
    }
    return LoopStatus.specStatus(loop, arts);
  }

  private Loop currentLoop() {
    String id = store.currentId().orElseThrow(() -> new ApiException(400, "没有活动 loop"));
    return store.get(id).orElseThrow(() -> new ApiException(404, "找不到 loop " + id));
  }

  private Loop loopByIdOrCurrent(String loopId) {
    if (loopId == null || loopId.isBlank()) {
      return currentLoop();
    }
    return store.get(loopId).orElseThrow(() -> new ApiException(404, "找不到 loop"));
  }

  private Loop loopOf(Map<String, Object> body) {
    String id = str(body, "loopId", "id");
    if (id != null) {
      return store.get(id).orElseThrow(() -> new ApiException(404, "找不到 loop " + id));
    }
    return currentLoop();
  }

  private static Task task(Loop loop, String taskId) {
    return loop.getTasks().stream()
        .filter(t -> taskId.equals(t.getId()))
        .findFirst()
        .orElseThrow(() -> new ApiException(404, "找不到任务 " + taskId));
  }

  private static Path workspaceCwd(Loop loop, String taskId) {
    if (taskId != null && !taskId.isBlank()) {
      return PtyHub.cwdOf(task(loop, taskId));
    }
    return PtyHub.cwdOf(loop);
  }

  private Path resolveWorkspaceCwd(
      String loopId, String taskId, String cwd, String sessionId, String workerId) {
    if (cwd != null && !cwd.isBlank()) {
      return Path.of(cwd).toAbsolutePath().normalize();
    }
    String sessionRef = firstNonBlank(sessionId, workerId);
    if (sessionRef != null) {
      SessionRecord rec =
          sessions
              .findRecord(sessionRef)
              .orElseThrow(() -> new ApiException(404, "找不到 session " + sessionRef));
      if (rec.cwd() != null && !rec.cwd().isBlank()) {
        return Path.of(rec.cwd()).toAbsolutePath().normalize();
      }
      return defaultWorkspaceCwd();
    }
    Optional<Loop> loop = loopByIdOrOptional(loopId);
    if (loop.isEmpty()) {
      loop = optionalCurrentLoop();
    }
    if (loop.isPresent()) {
      return workspaceCwd(loop.get(), taskId);
    }
    return defaultWorkspaceCwd();
  }

  private String resolveSkillKind(
      String loopId, String taskId, String kind, String sessionId, String workerId) {
    Optional<Loop> loop = loopByIdOrOptional(loopId);
    if (loop.isEmpty()) {
      loop = optionalCurrentLoop();
    }
    if (loop.isPresent() && taskId != null && !taskId.isBlank()) {
      return task(loop.get(), taskId).getAssignee();
    }
    String sessionRef = firstNonBlank(sessionId, workerId);
    if (sessionRef != null) {
      return sessions
          .findRecord(sessionRef)
          .map(SessionRecord::kind)
          .orElseThrow(() -> new ApiException(404, "找不到 session " + sessionRef));
    }
    if (loop.isPresent()) {
      return kindOf(loop.get());
    }
    if (kind != null && !kind.isBlank()) {
      return kind.trim();
    }
    return "cursor";
  }

  private Optional<Loop> optionalCurrentLoop() {
    return store.currentId().flatMap(store::get);
  }

  private Optional<Loop> loopByIdOrOptional(String loopId) {
    if (loopId == null || loopId.isBlank()) {
      return Optional.empty();
    }
    return store.get(loopId);
  }

  private static Path defaultWorkspaceCwd() {
    return Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
  }

  private static String firstNonBlank(String a, String b) {
    if (a != null && !a.isBlank()) {
      return a.trim();
    }
    if (b != null && !b.isBlank()) {
      return b.trim();
    }
    return null;
  }

  private static String kindOf(Loop loop) {
    if (loop.getMainAgent() != null && !loop.getMainAgent().isBlank()) {
      return loop.getMainAgent();
    }
    return loop.getMainKind();
  }

  private static SkillCatalog newCatalog() {
    Path home = Path.of(System.getProperty("user.home"));
    String env = System.getenv("CODEX_HOME");
    if (env != null && !env.isBlank()) {
      return new SkillCatalog(home, Path.of(env));
    }
    return new SkillCatalog(home);
  }

  private SkillPrompt.Result expandSkills(
      String kind, Path cwd, String message, Map<String, Object> body) {
    return SkillPrompt.expand(message, skillIds(body), newCatalog().list(kind, cwd));
  }

  private static List<String> skillIds(Map<String, Object> body) {
    if (body == null) {
      return List.of();
    }
    Object v = body.get("skillIds");
    if (!(v instanceof List<?> list)) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (Object item : list) {
      if (item != null && !item.toString().isBlank()) {
        out.add(item.toString().trim());
      }
    }
    return out;
  }

  private static void refuseIfMainHuman(Loop loop) {
    if ("human".equals(loop.getMainControl())) {
      throw new ApiException(409, "请先结束主 agent 终端接管");
    }
  }

  private static String require(String value, String error) {
    if (value == null || value.isBlank()) {
      throw new ApiException(400, error);
    }
    return value;
  }

  private static String str(Map<String, Object> body, String... keys) {
    if (body == null) {
      return null;
    }
    for (String key : keys) {
      Object v = body.get(key);
      if (v != null && !v.toString().isBlank()) {
        return v.toString().trim();
      }
    }
    return null;
  }

  private static boolean bool(Map<String, Object> body, String key) {
    if (body == null) {
      return false;
    }
    Object v = body.get(key);
    if (v instanceof Boolean b) {
      return b;
    }
    return v != null && "true".equalsIgnoreCase(v.toString());
  }

  private static Integer integer(Map<String, Object> body, String key) {
    if (body == null) {
      return null;
    }
    Object v = body.get(key);
    if (v instanceof Number n) {
      return n.intValue();
    }
    if (v == null || v.toString().isBlank()) {
      return null;
    }
    try {
      return Integer.parseInt(v.toString());
    } catch (NumberFormatException e) {
      throw new ApiException(400, "line 必须是数字");
    }
  }
}
