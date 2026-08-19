package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Stage;
import com.loopaide.store.Store;
import com.loopaide.store.Task;
import com.loopaide.workers.LiveMainTurns;
import com.loopaide.workers.MainAgent;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.AgentIoArchive;
import com.loopaide.workers.AgentIoLog;
import com.loopaide.workers.SessionJournal;
import com.loopaide.workers.SessionRecovery;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.SupervisorTurn;
import com.loopaide.workers.TaskLauncher;
import com.loopaide.workers.TurnRequest;
import com.loopaide.workers.UnknownKindException;
import com.loopaide.workers.WorkerTypes;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/** Deterministic scheduler. Kind names come only from registries. */
@Component
public final class DefaultLoopService implements LoopService {
  private static final Logger LOG = LoggerFactory.getLogger(DefaultLoopService.class);
  private static final String DEFAULT_CONTINUE = "继续完成该任务";
  private static final String MISSING_TASK_SESSION = "任务尚未绑定，无法继续";
  private static final int DEFAULT_GLOBAL_MAX = 8;
  private static final long DEFAULT_STUCK_MS = 300_000L;
  private static final long AUTO_TICK_COOLDOWN_MS = 15_000L;

  private final Store store;
  private final SubAgentRegistry subAgents;
  private final MainAgentRegistry mainAgents;
  private final TaskLauncher launcher;
  private final SessionJournal journal;
  private final ObjectMapper mapper = new ObjectMapper();
  private final ConcurrentMap<String, Long> lastAutoTickMs = new ConcurrentHashMap<>();
  private final ConcurrentMap<String, ArtifactSync.Snapshot> artifactSnapshots =
      new ConcurrentHashMap<>();

  public DefaultLoopService(Store store, SubAgentRegistry subAgents, MainAgentRegistry mainAgents) {
    this(store, subAgents, mainAgents, TaskLauncher.NOOP);
  }

  @Autowired
  public DefaultLoopService(
      Store store, SubAgentRegistry subAgents, MainAgentRegistry mainAgents, TaskLauncher launcher) {
    this.store = store;
    this.subAgents = subAgents;
    this.mainAgents = mainAgents;
    this.launcher = launcher == null ? TaskLauncher.NOOP : launcher;
    this.journal = new SessionJournal(store);
  }

  @Override
  public synchronized Loop plan(String goal, boolean newLoop, String mainKindOverride) {
    return planResult(goal, newLoop, mainKindOverride).loop();
  }

  @Override
  public synchronized String planAndReply(
      String goal, boolean newLoop, String mainKindOverride) {
    return planResult(goal, newLoop, mainKindOverride).assistantText();
  }

  private MainTurnResult planResult(String goal, boolean newLoop, String mainKindOverride) {
    Loop loop;
    if (newLoop || store.currentId().isEmpty()) {
      if (goal == null || goal.isBlank()) {
        throw new IllegalArgumentException("创建 loop 需要目标，请使用 loopaide plan \"<goal>\"");
      }
      SelectedMain selected = selectMain(mainKindOverride);
      loop =
          store.create(
              goal,
              selected.mainAgent,
              selected.mainKind,
              selected.mainAgentBin,
              selected.defaultSubAgent);
      loop = persist(loop);
    } else {
      loop = requireCurrent();
      refuseHumanMain(loop);
      if (goal != null && !goal.isBlank()) {
        loop.setGoal(goal);
        loop = persist(loop);
      }
    }
    refuseHumanMain(loop);
    return runMainTurnResult(loop, "plan", goal);
  }

  @Override
  public synchronized Loop plan(
      String name,
      String goal,
      String workspace,
      boolean newLoop,
      String mainKindOverride) {
    if (!newLoop) {
      return plan(goal, false, mainKindOverride);
    }
    if (goal == null || goal.isBlank()) {
      throw new IllegalArgumentException("创建 loop 需要目标");
    }
    SelectedMain selected = selectMain(mainKindOverride);
    Loop loop =
        store.create(
            name,
            goal,
            workspace,
            selected.mainAgent,
            selected.mainKind,
            selected.mainAgentBin,
            selected.defaultSubAgent);
    loop = persist(loop);
    return runMainTurn(loop, "plan", goal);
  }

  @Override
  public synchronized Loop tick(String loopId) {
    Loop loop = requireLoop(loopId);
    refuseHumanMain(loop);
    return runMainTurn(loop, "tick", null);
  }

  @Override
  public synchronized String chat(String loopId, String message) {
    return chat(loopId, message, null, null);
  }

  @Override
  public synchronized String chat(String loopId, String message, String cliMode, String model) {
    Loop loop = requireLoop(loopId);
    refuseHumanMain(loop);
    String text = PromptCitations.expand(message, cwdOf(loop));
    return runMainTurnResult(loop, "chat", text, cliMode, model).assistantText();
  }

  @Override
  public synchronized void watchOnce() {
    for (Loop listed : store.listLoops()) {
      Loop loop = store.get(listed.getId()).orElse(listed);
      syncArtifacts(loop);
      observe(loop);
      persist(loop);
      kickReady(loop.getId());
      Loop latest = store.get(loop.getId()).orElseThrow();
      if (LoopStatus.needsJudgment(latest) && canAutoTick(latest.getId())) {
        tick(latest.getId());
      }
    }
  }

  @Override
  public synchronized Loop continueTask(String loopId, String taskId, String prompt) {
    return continueTask(loopId, taskId, prompt, null, null);
  }

  @Override
  public synchronized Loop continueTask(
      String loopId, String taskId, String prompt, String cliMode, String model) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    if ("human".equals(task.getControl())) {
      throw new IllegalStateException("任务处于人工接管中，无法继续");
    }
    String text =
        prompt == null || prompt.isBlank()
            ? DEFAULT_CONTINUE
            : PromptCitations.expand(prompt, cwdOf(task));
    task.setLastEvent("user");
    task.setControl("harness");
    if (pidLive(task)) {
      task.getQueue().add(text);
      task.setUpdatedAt(now());
      return persist(loop);
    }
    task.setStatus("running");
    persist(loop);
    resumeTask(loop, task, text, cliMode, model);
    task.setStatus("running");
    task.setLastEvent("user");
    task.setUpdatedAt(now());
    return persist(loop);
  }

  @Override
  public synchronized Loop stop(String loopId, String taskId) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    task.setLastEvent("user");
    task.setControl("harness");
    if (task.getPid() != null) {
      ProcessHandle.of(task.getPid()).ifPresent(ProcessHandle::destroy);
    }
    task.setUpdatedAt(now());
    return persist(loop);
  }

  @Override
  public Loop stopMain(String loopId) {
    LiveMainTurns.signal(loopId);
    synchronized (this) {
      Loop loop = requireLoop(loopId);
      loop.setMainControl("harness");
      return persist(loop);
    }
  }

  @Override
  public synchronized Loop addTask(String loopId, String title, String assignee) {
    Loop loop = requireLoop(loopId);
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("任务标题不能为空");
    }
    String kind = assignee == null || assignee.isBlank() ? loop.getDefaultSubAgent() : assignee;
    requireSub(kind);
    Task task = new Task();
    task.setId(nextTaskId(loop));
    task.setTitle(title);
    task.setAssignee(kind);
    task.setStatus("pending");
    task.setControl("harness");
    task.setStage("f4");
    task.setUpdatedAt(now());
    loop.getTasks().add(task);
    rewriteTasksMd(loop);
    return persist(loop);
  }

  @Override
  public synchronized Loop assign(String loopId, String taskId, String assignee) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    SubAgent agent = requireSub(assignee);
    if (!agent.selectableAsSub()) {
      throw new IllegalArgumentException("不能把任务指派给 " + assignee);
    }
    task.setAssignee(agent.kind());
    task.setUpdatedAt(now());
    rewriteTasksMd(loop);
    return persist(loop);
  }

  @Override
  public synchronized Loop bind(String loopId, String taskId, String workerId) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    if (workerId == null || workerId.isBlank()) {
      throw new IllegalArgumentException("workerId 不能为空");
    }
    LoopStatus.requireNotMainBind(loop, workerId);
    String kind = kindOfWorker(workerId);
    requireSub(kind);
    String assignee = task.getAssignee();
    if (assignee == null || assignee.isBlank()) {
      task.setAssignee(kind);
    } else if (!assignee.equals(kind)) {
      throw new IllegalArgumentException("不能把任务绑定到不同来源的 worker");
    }
    task.setWorkerId(workerId);
    task.setUpdatedAt(now());
    return persist(loop);
  }

  @Override
  public synchronized Loop done(String loopId, String taskId) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    task.setStatus("done");
    task.setLastEvent("user");
    task.setUpdatedAt(now());
    persist(loop);
    return kickReady(loopId);
  }

  @Override
  public synchronized Loop fail(String loopId, String taskId) {
    Loop loop = requireLoop(loopId);
    Task task = requireTask(loop, taskId);
    task.setStatus("failed");
    task.setLastEvent("user");
    task.setUpdatedAt(now());
    return persist(loop);
  }

  @Override
  public synchronized Loop setMain(String loopId, String mainKind) {
    Loop loop = requireLoop(loopId);
    SelectedMain selected = selectMain(mainKind);
    loop.setMainAgent(selected.mainAgent);
    loop.setMainKind(selected.mainKind);
    loop.setMainAgentBin(selected.mainAgentBin);
    loop.setMainWorkerId("");
    loop.setMainCliMode("");
    loop.setMainPromptKind("");
    return persist(loop);
  }

  @Override
  public synchronized Loop kick(String loopId, String taskId) {
    Loop loop = requireLoop(loopId);
    syncArtifacts(loop);
    loop = persist(loop);
    Task task = requireTask(loop, taskId);
    if ("human".equals(task.getControl())) {
      throw new IllegalStateException("任务处于人工接管中，无法启动");
    }
    LoopStatus.requireNotMainBind(loop, task.getWorkerId());
    launchOrResume(loop, task);
    if (!terminal(task.getStatus())) {
      task.setStatus("running");
    }
    task.setUpdatedAt(now());
    return persist(loop);
  }

  @Override
  public synchronized Loop apply(String loopId) {
    Loop loop = requireLoop(loopId);
    LoopArtifacts arts = artifacts(loopId);
    ArtifactSync.Result synced = syncArtifacts(loop);
    SpecStatus status = synced.status();
    if (!status.applyReady()) {
      persist(loop);
      throw new SpecNotReadyException(status);
    }
    arts.writeTrigger("manual", now(), "apply");
    markStage(loop, "f1", "done", false);
    markStage(loop, "f2", "done", false);
    markStage(loop, "f3", "done", false);
    clearDoneFrom(loop, "f4");
    persist(loop);
    return kickReady(loopId);
  }

  @Override
  public synchronized Loop stageAdvance(String loopId, String stageId) {
    Loop loop = requireLoop(loopId);
    LoopArtifacts arts = artifacts(loopId);
    syncArtifacts(loop);
    loop = persist(loop);
    String current = LoopStatus.currentStage(loop);
    String want = stageId == null || stageId.isBlank() ? current : stageId;
    if (!want.equals(current)) {
      throw new IllegalArgumentException("当前段是 " + current + "，不能推进 " + want);
    }
    String blocked = LoopStatus.advanceBlockReason(loop, arts, want);
    if (blocked != null) {
      throw new IllegalArgumentException(blocked);
    }
    markStage(loop, want, "done", false);
    if ("f7".equals(want)) {
      Optional<String> next = LoopArtifacts.exitNext(arts.read(LoopArtifacts.EXIT).orElse(""));
      if (next.isPresent()) {
        loop.setRound(Math.max(1, loop.getRound()) + 1);
        clearDoneFrom(loop, next.get());
        persist(loop);
        return kickReady(loopId);
      }
      return persist(loop);
    }
    persist(loop);
    return kickReady(loopId);
  }

  @Override
  public synchronized Loop writeArtifact(String loopId, String name, String text) {
    Loop loop = requireLoop(loopId);
    LoopArtifacts arts = artifacts(loopId);
    ArtifactSync.Snapshot before = new ArtifactSync(arts).snapshot();
    arts.write(name, text == null ? "" : text);
    syncArtifacts(loop, before);
    return persist(loop);
  }

  @Override
  public synchronized SpecStatus specStatus(String loopId) {
    Loop loop = requireLoop(loopId);
    ArtifactSync.Result result = syncArtifacts(loop);
    persist(loop);
    return result.status();
  }

  @Override
  public synchronized Loop applyTurn(String loopId, SupervisorTurn turn) {
    Loop loop = requireLoop(loopId);
    applyTurnInMemory(loop, turn);
    persistArtifacts(loop, turn);
    return persist(loop);
  }

  @Override
  public synchronized Loop use(String loopId) {
    store.use(loopId);
    return requireLoop(loopId);
  }

  @Override
  public synchronized void archive(String loopId) {
    store.archive(loopId);
  }

  private Loop runMainTurn(Loop loop, String mode, String userMessage) {
    return runMainTurnResult(loop, mode, userMessage, null, null).loop();
  }

  private MainTurnResult runMainTurnResult(Loop loop, String mode, String userMessage) {
    return runMainTurnResult(loop, mode, userMessage, null, null);
  }

  private MainTurnResult runMainTurnResult(
      Loop loop, String mode, String userMessage, String cliMode, String model) {
    ArtifactSync.Result beforeSync = syncArtifacts(loop);
    loop = persist(loop);
    MainAgent main = mainAgents.get(loop.getMainKind());
    TurnRequest req =
        new TurnRequest(
            loop.getId(),
            loop.getGoal(),
            mode,
            userMessage,
            snapshot(loop, beforeSync.files()),
            "",
            cwdOf(loop),
            cliMode,
            model);
    String reply;
    try {
      reply = main.turn(req);
    } catch (RuntimeException e) {
      Loop latest = store.get(loop.getId()).orElse(loop);
      syncArtifacts(latest, beforeSync.files());
      String msg =
          e.getMessage() == null || e.getMessage().isBlank()
              ? "主 agent 本轮失败"
              : e.getMessage();
      if (!"已中断".equals(msg)) {
        latest.setNotes(msg);
      }
      persist(latest);
      throw new IllegalArgumentException(msg, e);
    }
    loop = store.get(loop.getId()).orElse(loop);
    ArtifactSync.Result afterSync = syncArtifacts(loop, beforeSync.files());
    loop = persist(loop);
    loop = dispatchMainTaskDiffs(loop, afterSync, beforeSync.afterTaskSnapshots());
    return new MainTurnResult(loop, reply == null ? "" : reply, afterSync);
  }

  private Loop dispatchMainTaskDiffs(
      Loop loop,
      ArtifactSync.Result sync,
      Map<String, ArtifactSync.TaskSnapshot> preTurnTasks) {
    for (Map.Entry<String, String> entry : sync.afterTaskPrompts().entrySet()) {
      String taskId = entry.getKey();
      ArtifactSync.TaskSnapshot before = preTurnTasks.get(taskId);
      if (before == null
          || (!"stuck".equals(before.status()) && !"failed".equals(before.status()))
          || sync.newTaskIds().contains(taskId)) {
        continue;
      }
      String oldPrompt = sync.beforeTaskPrompts().getOrDefault(taskId, "");
      String newPrompt = entry.getValue();
      if (newPrompt == null || newPrompt.isBlank() || newPrompt.equals(oldPrompt)) {
        continue;
      }
      Task task = requireTask(loop, taskId);
      if (before.workerId() == null || before.workerId().isBlank()) {
        task.setStatus(before.status());
        task.setLastEvent(MISSING_TASK_SESSION);
        task.setUpdatedAt(now());
        loop = persist(loop);
        continue;
      }
      task.setStatus("running");
      task.setLastEvent("main");
      task.setUpdatedAt(now());
      loop = persist(loop);
      task = requireTask(loop, taskId);
      try {
        resumeTask(loop, task, newPrompt);
        if (!terminal(task.getStatus())) {
          task.setStatus("running");
        }
        task.setUpdatedAt(now());
        loop = persist(loop);
      } catch (RuntimeException e) {
        loop = requireLoop(loop.getId());
        task = requireTask(loop, taskId);
        task.setStatus(before.status());
        task.setLastEvent(
            e.getMessage() == null || e.getMessage().isBlank() ? "任务继续失败" : e.getMessage());
        task.setUpdatedAt(now());
        loop = persist(loop);
      }
    }
    if (!sync.newTaskIds().isEmpty()) {
      return kickReady(loop.getId());
    }
    return requireLoop(loop.getId());
  }

  private void applyTurnInMemory(Loop loop, SupervisorTurn turn) {
    if (turn == null || turn.tasks() == null) {
      throw new IllegalArgumentException("主 agent 输出无法解析为监督 JSON");
    }
    for (SupervisorTurn.TaskSpec spec : turn.tasks()) {
      if (spec == null || spec.id() == null || spec.id().isBlank() || spec.title() == null || spec.title().isBlank()) {
        throw new IllegalArgumentException("主 agent 输出无法解析为监督 JSON");
      }
    }
    if (turn.goal() != null && !turn.goal().isBlank()) {
      loop.setGoal(turn.goal());
    }
    if (turn.notes() != null) {
      loop.setNotes(turn.notes());
    }
    Map<String, Task> byId = LoopStatus.byId(loop);
    for (SupervisorTurn.TaskSpec spec : turn.tasks()) {
      Task existing = byId.get(spec.id());
      if (existing == null) {
        Task task = new Task();
        task.setId(spec.id());
        task.setTitle(spec.title());
        task.setAssignee(
            spec.assignee() == null || spec.assignee().isBlank()
                ? loop.getDefaultSubAgent()
                : spec.assignee());
        task.setPrompt(spec.prompt() == null ? "" : spec.prompt());
        task.setCwd(loop.getWorkspace());
        task.setDependsOn(spec.dependsOn() == null ? List.of() : new ArrayList<>(spec.dependsOn()));
        task.setStage(spec.stage());
        task.setStatus("pending");
        task.setControl("harness");
        task.setUpdatedAt(now());
        loop.getTasks().add(task);
        byId.put(task.getId(), task);
      } else {
        existing.setTitle(spec.title());
        if (spec.assignee() != null && !spec.assignee().isBlank()) {
          existing.setAssignee(spec.assignee());
        }
        if (spec.prompt() != null) {
          existing.setPrompt(spec.prompt());
        }
        if (spec.dependsOn() != null) {
          existing.setDependsOn(new ArrayList<>(spec.dependsOn()));
        }
        if (spec.stage() != null && !spec.stage().isBlank()) {
          existing.setStage(spec.stage());
        }
        existing.setUpdatedAt(now());
      }
    }
  }

  private Loop kickReady(String loopId) {
    Loop loop = requireLoop(loopId);
    syncArtifacts(loop);
    if ("done".equals(loop.getStatus()) || "done".equals(LoopStatus.derive(loop))) {
      return persist(loop);
    }
    boolean triggered = true;
    Map<String, Task> byId = LoopStatus.byId(loop);
    int available = availableSlots(loop);
    List<Task> batch = new ArrayList<>();
    for (Task task : loop.getTasks()) {
      if (available <= 0) {
        break;
      }
      if (!LoopStatus.ready(task, loop, byId, triggered)) {
        continue;
      }
      batch.add(task);
      available--;
    }
    ConcurrentMap<String, RuntimeException> errors = new ConcurrentHashMap<>();
    batch.parallelStream()
        .forEach(
            task -> {
              try {
                launchOrResume(loop, task);
              } catch (RuntimeException e) {
                errors.put(task.getId(), e);
              }
            });
    for (Task task : batch) {
      RuntimeException err = errors.get(task.getId());
      if (err != null) {
        task.setStatus("failed");
        task.setLastEvent(err.getMessage() == null ? "启动失败" : err.getMessage());
      } else if (!terminal(task.getStatus())) {
        task.setStatus("running");
      }
      task.setUpdatedAt(now());
    }
    return persist(loop);
  }

  private void launchOrResume(Loop loop, Task task) {
    LoopStatus.requireNotMainBind(loop, task.getWorkerId());
    if ("human".equals(task.getControl())) {
      throw new IllegalStateException("任务处于人工接管中，无法启动");
    }
    SubAgent agent = agentFor(task, loop);
    Path cwd = cwdOf(task);
    String workerId = task.getWorkerId();
    WorkerTypes.SpawnSpec spec;
    String sessionId = null;
    String mode = "spawn";
    if (workerId == null || workerId.isBlank()) {
      spec = agent.spawn(new WorkerTypes.SpawnRequest(task.getPrompt(), cwd));
    } else {
      sessionId =
          agent
              .parseNativeId(workerId)
              .orElseThrow(() -> new IllegalArgumentException("无法解析 workerId"));
      mode = "resume";
      spec =
          SessionRecovery.resumeOrReplay(
              agent,
              sessionId,
              task.getPrompt(),
              cwd,
              journal,
              loop.getId(),
              task.getId(),
              snapshot(loop, new ArtifactSync(artifacts(loop.getId())).snapshot()));
    }
    start(agent, spec, loop, task, task.getPrompt(), mode, sessionId, workerId);
  }

  private void resumeTask(Loop loop, Task task, String prompt) {
    resumeTask(loop, task, prompt, null, null);
  }

  private void resumeTask(Loop loop, Task task, String prompt, String cliMode, String model) {
    LoopStatus.requireNotMainBind(loop, task.getWorkerId());
    String workerId = task.getWorkerId();
    if (workerId == null || workerId.isBlank()) {
      throw new IllegalStateException("任务尚未绑定，无法继续");
    }
    SubAgent agent = agentFor(task, loop);
    String nativeId =
        agent
            .parseNativeId(workerId)
            .orElseThrow(() -> new IllegalArgumentException("无法解析 workerId"));
    WorkerTypes.SpawnSpec spec =
        SessionRecovery.resumeOrReplay(
            agent,
            nativeId,
            prompt,
            cwdOf(task),
            journal,
            loop.getId(),
            task.getId(),
            snapshot(loop, new ArtifactSync(artifacts(loop.getId())).snapshot()),
            cliMode,
            model);
    start(agent, spec, loop, task, prompt, "continue", nativeId, workerId);
  }

  private void start(
      SubAgent agent,
      WorkerTypes.SpawnSpec spec,
      Loop loop,
      Task task,
      String prompt,
      String mode,
      String sessionId,
      String workerId) {
    AgentRunLog run =
        new AgentRunLog(
            UUID.randomUUID().toString(),
            loop.getId(),
            task.getId(),
            agent.kind(),
            mode,
            spec.cwd(),
            System.nanoTime(),
            new AtomicReference<>(sessionId),
            new AtomicReference<>(workerId),
            new AtomicReference<>(""));
    String inputLine =
        AgentIoLog.input(
            run.requestId(),
            run.loopId(),
            run.taskId(),
            run.kind(),
            run.mode(),
            sessionId,
            workerId,
            run.cwd(),
            prompt);
    LOG.info("{}", inputLine);
    AgentIoArchive.append(store, run.loopId(), inputLine);
    journal.input(loop.getId(), task.getId(), run.requestId(), mode, sessionId, prompt);
    Optional<TaskLauncher.Started> started;
    try {
      started =
          launcher.launch(
              agent, spec, loop.getId(), task.getId(), listener(loop.getId(), task.getId(), run));
    } catch (RuntimeException e) {
      logTaskOutput(run, null, null, "launch_error", e.getMessage());
      throw e;
    }
    started.ifPresent(
        s -> {
          task.setPid(s.pid());
          if (s.workerId() != null && !s.workerId().isBlank()) {
            LoopStatus.requireNotMainBind(loop, s.workerId());
            task.setWorkerId(s.workerId());
            run.workerId().set(s.workerId());
            agent.parseNativeId(s.workerId()).ifPresent(run.sessionId()::set);
          }
        });
    if (started.isPresent()) {
      journal.process(
          loop.getId(),
          task.getId(),
          run.requestId(),
          mode,
          run.sessionId().get(),
          started.get().pid());
    }
    if (started.isEmpty()) {
      logTaskOutput(run, null, null, "not_started", "");
      journal.terminal(loop.getId(), task.getId(), run.requestId(), mode, sessionId, null, "not_started");
    }
    copyLaunchState(loop, task);
  }

  private TaskLauncher.Listener listener(String loopId, String taskId, AgentRunLog run) {
    return new TaskLauncher.Listener() {
      @Override
      public void onEvent(WorkerTypes.StreamEvent event, String workerId, long pid) {
        if (event.nativeSessionId() != null && !event.nativeSessionId().isBlank()) {
          run.sessionId().set(event.nativeSessionId());
        }
        if (workerId != null && !workerId.isBlank()) {
          run.workerId().set(workerId);
        }
        if (event.text() != null && !event.text().isBlank()) {
          run.output().set(event.text());
        }
        journal.stream(loopId, taskId, run.requestId(), run.mode(), run.sessionId().get(), event);
        applyEvent(loopId, taskId, event, workerId, pid);
      }

      @Override
      public void onExit(int exitCode, boolean terminalSuccess, boolean terminalFailure, long pid) {
        String status =
            terminalFailure
                ? "failure"
                : terminalSuccess && exitCode == 0 ? "success" : "exit_" + exitCode;
        logTaskOutput(run, pid, exitCode, status, run.output().get());
        journal.terminal(loopId, taskId, run.requestId(), run.mode(), run.sessionId().get(), exitCode, status);
        applyExit(loopId, taskId, exitCode, terminalSuccess, terminalFailure, pid);
      }
    };
  }

  private void logTaskOutput(
      AgentRunLog run, Long pid, Integer exitCode, String status, String output) {
    String line =
        AgentIoLog.output(
            run.requestId(),
            run.loopId(),
            run.taskId(),
            run.kind(),
            run.mode(),
            run.sessionId().get(),
            run.workerId().get(),
            run.cwd(),
            pid,
            exitCode,
            status,
            (System.nanoTime() - run.startedAt()) / 1_000_000L,
            output);
    if ("success".equals(status)) {
      LOG.info("{}", line);
    } else {
      LOG.warn("{}", line);
    }
    AgentIoArchive.append(store, run.loopId(), line);
  }

  private void applyEvent(
      String loopId, String taskId, WorkerTypes.StreamEvent event, String workerId, long pid) {
    store
        .get(loopId)
        .ifPresent(
            loop -> {
              Task task = LoopStatus.byId(loop).get(taskId);
              if (task == null || userMarked(task)) {
                return;
              }
              if (task.getPid() != null && pid != task.getPid()) {
                return;
              }
              if ("user".equals(task.getLastEvent()) && task.getPid() == null) {
                return;
              }
              if (workerId != null && !workerId.isBlank()) {
                try {
                  LoopStatus.requireNotMainBind(loop, workerId);
                  task.setWorkerId(workerId);
                } catch (IllegalArgumentException e) {
                  task.setStatus("failed");
                  task.setLastEvent("任务不能占用主 agent session");
                  task.setUpdatedAt(now());
                  loop.setStatus(LoopStatus.derive(loop));
                  store.put(loop);
                  return;
                }
              }
              task.setPid(pid);
              if (event.type() != null && !event.type().isBlank()) {
                task.setLastEvent(event.type());
              }
              task.setUpdatedAt(now());
              boolean queued = task.getQueue() != null && !task.getQueue().isEmpty();
              if (event.terminalSuccess()) {
                if (!queued) {
                  task.setStatus("done");
                }
              } else if (event.terminalFailure()) {
                task.setStatus("failed");
              }
              loop.setStatus(LoopStatus.derive(loop));
              store.put(loop);
              if (terminal(task.getStatus())) {
                kickReady(loopId);
              }
            });
  }

  private void applyExit(
      String loopId, String taskId, int exitCode, boolean terminalSuccess, boolean terminalFailure, long pid) {
    store
        .get(loopId)
        .ifPresent(
            loop -> {
              Task task = LoopStatus.byId(loop).get(taskId);
              if (task == null || userMarked(task)) {
                return;
              }
              if (task.getPid() != null && pid != task.getPid()) {
                return;
              }
              if (drainQueue(loop, task)) {
                return;
              }
              if ("user".equals(task.getLastEvent())) {
                task.setPid(null);
                task.setUpdatedAt(now());
                store.put(loop);
                return;
              }
              if (terminal(task.getStatus())) {
                return;
              }
              if (terminalFailure || exitCode != 0) {
                task.setStatus("failed");
                task.setLastEvent(exitCode != 0 ? "进程退出 " + exitCode : "启动失败");
              } else if (terminalSuccess) {
                task.setStatus("done");
              } else if (!"human".equals(task.getControl())) {
                task.setStatus("failed");
                task.setLastEvent("idle");
              }
              task.setUpdatedAt(now());
              loop.setStatus(LoopStatus.derive(loop));
              store.put(loop);
              if (terminal(task.getStatus())) {
                kickReady(loopId);
              }
            });
  }

  private void copyLaunchState(Loop loop, Task task) {
    store
        .get(loop.getId())
        .ifPresent(
            fresh -> {
              Task ft = LoopStatus.byId(fresh).get(task.getId());
              if (ft == null) {
                return;
              }
              if (ft.getWorkerId() != null && !ft.getWorkerId().isBlank()) {
                task.setWorkerId(ft.getWorkerId());
              }
              if (ft.getPid() != null) {
                task.setPid(ft.getPid());
              }
              if (ft.getLastEvent() != null && !ft.getLastEvent().isBlank()) {
                task.setLastEvent(ft.getLastEvent());
              }
              if (terminal(ft.getStatus())) {
                task.setStatus(ft.getStatus());
              }
            });
  }

  private void observe(Loop loop) {
    Instant now = Instant.now();
    long stuckMs = stuckMs();
    for (Task task : loop.getTasks()) {
      if ("human".equals(task.getControl())
          || userMarked(task)
          || "user".equals(task.getLastEvent())) {
        continue;
      }
      if (!"running".equals(task.getStatus()) && !"stuck".equals(task.getStatus())) {
        continue;
      }
      if (task.getPid() != null
          && ProcessHandle.of(task.getPid()).map(h -> !h.isAlive()).orElse(true)) {
        task.setStatus("failed");
        task.setLastEvent("进程已退出");
        task.setUpdatedAt(now.toString());
        continue;
      }
      String workerId = task.getWorkerId();
      if (workerId == null || workerId.isBlank()) {
        continue;
      }
      Instant updated = parseInstant(task.getUpdatedAt());
      if (updated != null && Duration.between(updated, now).toMillis() >= stuckMs) {
        task.setStatus("stuck");
        task.setLastEvent("stuck");
      }
    }
  }

  private boolean canAutoTick(String loopId) {
    long now = System.currentTimeMillis();
    Long prev = lastAutoTickMs.get(loopId);
    if (prev != null && now - prev < AUTO_TICK_COOLDOWN_MS) {
      return false;
    }
    lastAutoTickMs.put(loopId, now);
    return true;
  }

  private static boolean terminal(String status) {
    return "done".equals(status) || "failed".equals(status);
  }

  private static boolean userMarked(Task task) {
    return "user".equals(task.getLastEvent()) && terminal(task.getStatus());
  }

  private static Instant parseInstant(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static long stuckMs() {
    String raw = System.getenv("LOOP_STUCK_MS");
    if (raw == null || raw.isBlank()) {
      return DEFAULT_STUCK_MS;
    }
    try {
      return Long.parseLong(raw.trim());
    } catch (NumberFormatException e) {
      return DEFAULT_STUCK_MS;
    }
  }

  private SubAgent agentFor(Task task, Loop loop) {
    String kind = task.getAssignee();
    if (kind == null || kind.isBlank()) {
      kind = loop.getDefaultSubAgent();
    }
    return requireSub(kind);
  }

  private SubAgent requireSub(String kind) {
    if (kind == null || kind.isBlank()) {
      throw new UnknownKindException("未知 subagent：。已注册：" + registeredSubKinds());
    }
    return subAgents.get(kind);
  }

  private SelectedMain selectMain(String override) {
    List<SubAgent> discovered =
        subAgents.all().stream()
            .filter(SubAgent::selectableAsMain)
            .filter(a -> a.discover().isPresent())
            .toList();
    if (override != null && !override.isBlank()) {
      var asSub = subAgents.find(override);
      if (asSub.isPresent() && asSub.get().selectableAsMain() && asSub.get().discover().isPresent()) {
        return selectedFrom(asSub.get());
      }
      var asMain = mainAgents.find(override);
      if (asMain.isPresent() && asMain.get().discover().isPresent()) {
        return selectedFrom(asMain.get());
      }
      throw new UnknownKindException("未知主 agent：" + override + "。已发现：" + registeredSubKinds());
    }
    if (discovered.isEmpty()) {
      throw new IllegalStateException("未发现任何可作主 agent 的 CLI，请先安装已注册 adapter");
    }
    if (discovered.size() > 1) {
      String names = discovered.stream().map(SubAgent::kind).collect(Collectors.joining("、"));
      throw new IllegalStateException("发现多种主 agent，请指定 --main：" + names);
    }
    return selectedFrom(discovered.getFirst());
  }

  private SelectedMain selectedFrom(SubAgent sub) {
    MainAgent main = resolveMainAgent(sub);
    String bin = sub.discover().map(d -> d.binary().toString()).orElse("");
    return new SelectedMain(sub.kind(), main.kind(), bin, pickDefaultSub(sub.kind()));
  }

  private SelectedMain selectedFrom(MainAgent main) {
    SubAgent sub = matchSubForMain(main);
    String bin =
        sub.discover()
            .map(d -> d.binary().toString())
            .orElseGet(() -> main.discover().map(d -> d.binary().toString()).orElse(""));
    return new SelectedMain(sub.kind(), main.kind(), bin, pickDefaultSub(sub.kind()));
  }

  private MainAgent resolveMainAgent(SubAgent sub) {
    var same = mainAgents.find(sub.kind());
    if (same.isPresent()) {
      return same.get();
    }
    for (MainAgent candidate : mainAgents.all()) {
      if (candidate.kind().endsWith("-" + sub.kind())) {
        return candidate;
      }
      if (candidate.discover().map(d -> sub.kind().equals(d.kind())).orElse(false)) {
        return candidate;
      }
    }
    throw new UnknownKindException("未知主 agent：" + sub.kind() + "。已注册：" + registeredMainKinds());
  }

  private SubAgent matchSubForMain(MainAgent main) {
    var same = subAgents.find(main.kind());
    if (same.isPresent()) {
      return same.get();
    }
    String kind = main.kind();
    int dash = kind.lastIndexOf('-');
    if (dash >= 0 && dash + 1 < kind.length()) {
      var suffix = subAgents.find(kind.substring(dash + 1));
      if (suffix.isPresent()) {
        return suffix.get();
      }
    }
    if (main.discover().isPresent()) {
      var byDisc = subAgents.find(main.discover().get().kind());
      if (byDisc.isPresent()) {
        return byDisc.get();
      }
    }
    throw new UnknownKindException("未知主 agent：" + main.kind() + "。已注册：" + registeredSubKinds());
  }

  private String pickDefaultSub(String mainAgent) {
    for (SubAgent agent : subAgents.all()) {
      if (agent.selectableAsSub() && agent.discover().isPresent() && !agent.kind().equals(mainAgent)) {
        return agent.kind();
      }
    }
    return mainAgent;
  }

  private int availableSlots(Loop loop) {
    int loopSlots = Math.max(0, loop.getMaxRunning() - LoopStatus.runningSlots(loop));
    int globalSlots = Math.max(0, globalMaxRunning() - globalRunningSlots());
    return Math.min(loopSlots, globalSlots);
  }

  private int globalMaxRunning() {
    String raw = System.getenv("LOOP_MAX_RUNNING");
    if (raw == null || raw.isBlank()) {
      return DEFAULT_GLOBAL_MAX;
    }
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      return DEFAULT_GLOBAL_MAX;
    }
  }

  private int globalRunningSlots() {
    int n = 0;
    for (Loop loop : store.listLoops()) {
      n += LoopStatus.runningSlots(loop);
    }
    return n;
  }

  private String snapshot(Loop loop, ArtifactSync.Snapshot artifactSnapshot) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("goal", loop.getGoal());
    body.put("loopStatus", LoopStatus.derive(loop));
    List<Map<String, Object>> tasks = new ArrayList<>();
    for (Task task : loop.getTasks()) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", task.getId());
      row.put("title", task.getTitle());
      row.put("status", task.getStatus());
      row.put("assignee", task.getAssignee());
      row.put("workerId", task.getWorkerId());
      row.put("control", task.getControl());
      row.put("stage", LoopStatus.effectiveStage(task));
      row.put("dependsOn", task.getDependsOn());
      row.put("lastEvent", task.getLastEvent());
      row.put("updatedAt", task.getUpdatedAt());
      tasks.add(row);
    }
    body.put("tasks", tasks);
    body.put("artifacts", artifactSnapshot.contents());
    body.put("currentStage", LoopStatus.currentStage(loop));
    body.put("round", loop.getRound());
    try {
      return mapper.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("无法序列化任务快照", e);
    }
  }

  private void persistArtifacts(Loop loop, SupervisorTurn turn) {
    LoopArtifacts arts = artifacts(loop.getId());
    if (turn.goal() != null && !turn.goal().isBlank()) {
      String old = arts.read(LoopArtifacts.GOAL).orElse("");
      arts.writeGoalLine(turn.goal());
      if (!norm(old).equals(norm(turn.goal() + "\n")) && !norm(old).equals(norm(turn.goal()))) {
        reopenGoal(loop);
      }
    }
    if (turn.criteria() != null && !turn.criteria().isEmpty()) {
      String old = arts.read(LoopArtifacts.SPEC).orElse("");
      List<String> ids = new ArrayList<>();
      List<String> texts = new ArrayList<>();
      List<String> cites = new ArrayList<>();
      for (var c : turn.criteria()) {
        ids.add(c.id());
        texts.add(c.text());
        cites.add(c.cite());
      }
      String spec = LoopArtifacts.formatSpec(ids, texts, cites);
      arts.write(LoopArtifacts.SPEC, spec);
      if (!old.isBlank() && !norm(old).equals(norm(spec))) {
        reopenGoal(loop);
      }
    }
    if (turn.design() != null && !turn.design().isBlank()) {
      arts.write(LoopArtifacts.DESIGN, turn.design().endsWith("\n") ? turn.design() : turn.design() + "\n");
    }
    if (turn.tasks() != null && !turn.tasks().isEmpty()) {
      arts.write(LoopArtifacts.TASKS, LoopArtifacts.formatTasks(loop.getTasks()));
    }
    writeOptionalArtifact(arts, LoopArtifacts.VERIFY, turn.verify());
    writeOptionalArtifact(arts, LoopArtifacts.DECISIONS, turn.decisions());
    writeOptionalArtifact(arts, LoopArtifacts.EXIT, turn.exit());
  }

  private static void writeOptionalArtifact(LoopArtifacts arts, String name, String text) {
    if (text == null || text.isBlank()) {
      return;
    }
    arts.write(name, text.endsWith("\n") ? text : text + "\n");
  }

  private void rewriteTasksMd(Loop loop) {
    artifacts(loop.getId()).write(LoopArtifacts.TASKS, LoopArtifacts.formatTasks(loop.getTasks()));
  }

  private void reopenGoal(Loop loop) {
    markStage(loop, "f1", "pending", false);
    if (artifacts(loop.getId()).triggerAt().isEmpty()) {
      return;
    }
    for (String id : List.of("f3", "f4", "f5", "f6", "f7")) {
      Stage stage = LoopStatus.stage(loop, id);
      if (stage != null) {
        stage.setStale(true);
      }
    }
  }

  private void markStage(Loop loop, String id, String status, boolean stale) {
    Stage stage = LoopStatus.stage(loop, id);
    if (stage == null) {
      return;
    }
    stage.setStatus(status);
    stage.setStale(stale);
  }

  private void clearDoneFrom(Loop loop, String fromId) {
    int idx = Stage.IDS.indexOf(fromId);
    if (idx < 0 || loop.getStages() == null) {
      return;
    }
    for (int i = idx; i < loop.getStages().size(); i++) {
      Stage stage = loop.getStages().get(i);
      stage.setStatus("pending");
      stage.setStale(false);
    }
  }

  private LoopArtifacts artifacts(String loopId) {
    LoopArtifacts arts = store.artifacts(loopId);
    if (arts == null) {
      throw new IllegalStateException("找不到 loop 产物 " + loopId);
    }
    return arts;
  }

  private ArtifactSync.Result syncArtifacts(Loop loop) {
    return syncArtifacts(loop, artifactSnapshots.get(loop.getId()));
  }

  private ArtifactSync.Result syncArtifacts(Loop loop, ArtifactSync.Snapshot before) {
    ArtifactSync.Result result = new ArtifactSync(artifacts(loop.getId())).synchronize(loop, before);
    artifactSnapshots.put(loop.getId(), result.files());
    if (result.goalChanged() || result.specChanged()) {
      reopenGoal(loop);
    }
    return result;
  }

  private boolean drainQueue(Loop loop, Task task) {
    if (task.getQueue() == null || task.getQueue().isEmpty()) {
      return false;
    }
    String next = task.getQueue().removeFirst();
    task.setPid(null);
    task.setStatus("running");
    task.setLastEvent("user");
    store.put(loop);
    resumeTask(loop, task, next);
    if (!terminal(task.getStatus())) {
      task.setStatus("running");
    }
    task.setUpdatedAt(now());
    store.put(loop);
    return true;
  }

  private static boolean pidLive(Task task) {
    if (task.getPid() == null) {
      return false;
    }
    return ProcessHandle.of(task.getPid()).map(ProcessHandle::isAlive).orElse(false);
  }

  private static String norm(String text) {
    return text == null ? "" : text.strip();
  }

  private Loop persist(Loop loop) {
    loop.setStatus(LoopStatus.derive(loop));
    store.put(loop);
    return store.get(loop.getId()).orElseThrow(() -> new IllegalStateException("找不到 loop " + loop.getId()));
  }

  private Loop requireCurrent() {
    String id =
        store
            .currentId()
            .orElseThrow(() -> new IllegalStateException("没有活动 loop，请先执行 loopaide plan \"<goal>\""));
    return requireLoop(id);
  }

  private Loop requireLoop(String loopId) {
    String id = loopId;
    if (id == null || id.isBlank()) {
      id =
          store
              .currentId()
              .orElseThrow(() -> new IllegalStateException("没有活动 loop，请先执行 loopaide plan \"<goal>\""));
    }
    final String resolved = id;
    return store.get(resolved).orElseThrow(() -> new IllegalArgumentException("找不到 loop " + resolved));
  }

  private Task requireTask(Loop loop, String taskId) {
    Task task = LoopStatus.byId(loop).get(taskId);
    if (task == null) {
      throw new IllegalArgumentException("找不到任务 " + taskId);
    }
    return task;
  }

  private void refuseHumanMain(Loop loop) {
    if ("human".equals(loop.getMainControl())) {
      throw new IllegalStateException("主 agent 处于终端接管中，请先结束接管");
    }
  }

  private String nextTaskId(Loop loop) {
    Set<String> ids = LoopStatus.byId(loop).keySet();
    int n = 1;
    while (ids.contains("t" + n)) {
      n++;
    }
    return "t" + n;
  }

  private static String kindOfWorker(String workerId) {
    int colon = workerId.indexOf(':');
    if (colon <= 0) {
      throw new IllegalArgumentException("无效的 workerId");
    }
    return workerId.substring(0, colon);
  }

  private static Path cwdOf(Task task) {
    if (task.getCwd() == null || task.getCwd().isBlank()) {
      return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    }
    return Path.of(task.getCwd()).toAbsolutePath().normalize();
  }

  private static Path cwdOf(Loop loop) {
    if (loop.getWorkspace() != null && !loop.getWorkspace().isBlank()) {
      return Path.of(loop.getWorkspace()).toAbsolutePath().normalize();
    }
    if (loop.getTasks() != null) {
      for (Task task : loop.getTasks()) {
        if (task.getCwd() != null && !task.getCwd().isBlank()) {
          return cwdOf(task);
        }
      }
    }
    return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
  }

  private record MainTurnResult(
      Loop loop, String assistantText, ArtifactSync.Result artifactSync) {}

  private record AgentRunLog(
      String requestId,
      String loopId,
      String taskId,
      String kind,
      String mode,
      Path cwd,
      long startedAt,
      AtomicReference<String> sessionId,
      AtomicReference<String> workerId,
      AtomicReference<String> output) {}

  private String registeredSubKinds() {
    return subAgents.all().stream().map(SubAgent::kind).collect(Collectors.joining("、"));
  }

  private String registeredMainKinds() {
    return mainAgents.all().stream().map(MainAgent::kind).collect(Collectors.joining("、"));
  }

  private static String now() {
    return Instant.now().toString();
  }

  private record SelectedMain(
      String mainAgent, String mainKind, String mainAgentBin, String defaultSubAgent) {}
}
