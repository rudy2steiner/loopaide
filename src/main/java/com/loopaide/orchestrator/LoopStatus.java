package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Stage;
import com.loopaide.store.Task;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class LoopStatus {
  private LoopStatus() {}

  public static String derive(Loop loop) {
    var tasks = loop.getTasks();
    if (tasks != null) {
      for (Task task : tasks) {
        String status = task.getStatus();
        if ("failed".equals(status) || "stuck".equals(status)) {
          return "blocked";
        }
      }
    }
    Stage f7 = stage(loop, "f7");
    if (f7 != null && stageComplete(f7)) {
      return "done";
    }
    return "running";
  }

  public static boolean ready(Task task, Loop loop, Map<String, Task> byId) {
    return ready(task, loop, byId, true);
  }

  public static boolean ready(Task task, Loop loop, Map<String, Task> byId, boolean triggered) {
    if (!triggered) {
      return false;
    }
    if ("done".equals(loop.getStatus()) || "done".equals(derive(loop))) {
      return false;
    }
    if (!"pending".equals(task.getStatus())) {
      return false;
    }
    if (task.getPrompt() == null || task.getPrompt().isBlank()) {
      return false;
    }
    if ("human".equals(task.getControl())) {
      return false;
    }
    String workerId = task.getWorkerId();
    if (workerId != null && !workerId.isBlank() && workerId.equals(loop.getMainWorkerId())) {
      return false;
    }
    if (!priorStagesDone(loop, effectiveStage(task))) {
      return false;
    }
    for (String dep : task.getDependsOn()) {
      Task parent = byId.get(dep);
      if (parent == null || !"done".equals(parent.getStatus())) {
        return false;
      }
    }
    return true;
  }

  public static boolean priorStagesDone(Loop loop, String taskStage) {
    String stageId = taskStage == null || taskStage.isBlank() ? "f4" : taskStage;
    int idx = Stage.IDS.indexOf(stageId);
    if (idx < 0) {
      idx = Stage.IDS.indexOf("f4");
    }
    int firstRuntime = Stage.IDS.indexOf("f4");
    List<Stage> stages = loop.getStages();
    if (stages == null) {
      return idx <= firstRuntime;
    }
    for (int i = Math.max(firstRuntime, 0); i < idx; i++) {
      Stage stage = i < stages.size() ? stages.get(i) : null;
      if (!stageComplete(stage)) {
        return false;
      }
    }
    return true;
  }

  public static String currentStage(Loop loop) {
    List<Stage> stages = loop.getStages();
    if (stages == null || stages.isEmpty()) {
      return "f1";
    }
    for (Stage stage : stages) {
      if (stage == null) {
        continue;
      }
      if (!stageComplete(stage)) {
        return stage.getId();
      }
    }
    return stages.getLast().getId();
  }

  public static boolean stageComplete(Stage stage) {
    return stage != null && "done".equals(stage.getStatus()) && !stage.isStale();
  }

  public static String effectiveStage(Task task) {
    String stage = task == null ? null : task.getStage();
    return stage == null || stage.isBlank() ? "f4" : stage;
  }

  public static Stage stage(Loop loop, String id) {
    if (loop.getStages() == null) {
      return null;
    }
    for (Stage stage : loop.getStages()) {
      if (stage != null && id.equals(stage.getId())) {
        return stage;
      }
    }
    return null;
  }

  public static boolean anyStale(Loop loop, String... ids) {
    for (String id : ids) {
      Stage stage = stage(loop, id);
      if (stage != null && stage.isStale()) {
        return true;
      }
    }
    return false;
  }

  public static SpecStatus specStatus(Loop loop, LoopArtifacts arts) {
    return specStatus(
        loop, name -> arts == null ? "" : arts.read(name).orElse(""));
  }

  static SpecStatus specStatus(Loop loop, Function<String, String> artifactText) {
    List<SpecStatus.Gap> gaps = new ArrayList<>();
    String goalMd = artifactText.apply(LoopArtifacts.GOAL);
    String specMd = artifactText.apply(LoopArtifacts.SPEC);
    String designMd = artifactText.apply(LoopArtifacts.DESIGN);
    String tasksMd = artifactText.apply(LoopArtifacts.TASKS);
    if (!LoopArtifacts.hasGoalText(goalMd)) {
      gaps.add(new SpecStatus.Gap("missing_goal", "缺少目标，请在 goal.md 写下非空目标"));
    }
    LoopArtifacts.TasksParse parsed = LoopArtifacts.tryParseTasks(tasksMd);
    List<Task> graph;
    if (tasksMd != null && !tasksMd.isBlank() && !parsed.ok()) {
      gaps.add(new SpecStatus.Gap("unparseable_tasks", "tasks.md 无法解析"));
      graph = List.of();
    } else if (parsed.ok() && (tasksMd != null && !tasksMd.isBlank())) {
      graph = parsed.tasks();
    } else {
      graph = loop == null || loop.getTasks() == null ? List.of() : loop.getTasks();
    }
    if (parsed.ok() || tasksMd == null || tasksMd.isBlank()) {
      if (cyclic(graph)) {
        gaps.add(new SpecStatus.Gap("cyclic_graph", "任务图存在循环依赖"));
      }
      boolean missingAssignee = false;
      boolean missingPrompt = false;
      boolean anyF4 = false;
      for (Task task : graph) {
        String st = effectiveStage(task);
        if ("f4".equals(st)) {
          anyF4 = true;
        }
        if ("f4".equals(st) || "f5".equals(st)) {
          if (task.getAssignee() == null || task.getAssignee().isBlank()) {
            missingAssignee = true;
          }
          if (task.getPrompt() == null || task.getPrompt().isBlank()) {
            missingPrompt = true;
          }
        }
      }
      if (missingAssignee) {
        gaps.add(new SpecStatus.Gap("missing_assignee", "存在缺少执行者的 f4/f5 任务"));
      }
      if (missingPrompt) {
        gaps.add(new SpecStatus.Gap("missing_prompt", "存在缺少 prompt 的 f4/f5 任务"));
      }
      if (!anyF4 && !LoopArtifacts.noActDeclared(designMd)) {
        gaps.add(new SpecStatus.Gap("no_act_work", "没有 f4 任务，且 design.md 未写明无需 Act"));
      }
    }
    if (!citationsOk(specMd)) {
      gaps.add(new SpecStatus.Gap("invalid_citation", "spec.md 中的文件行引用无法在工作区内解析"));
    }
    return new SpecStatus(gaps.isEmpty(), List.copyOf(gaps));
  }

  public static String advanceBlockReason(Loop loop, LoopArtifacts arts, String stageId) {
    if (!tasksOnStageDone(loop, stageId)) {
      return stageId + " 仍有未完成任务";
    }
    String goalMd = arts == null ? "" : arts.read(LoopArtifacts.GOAL).orElse("");
    String specMd = arts == null ? "" : arts.read(LoopArtifacts.SPEC).orElse("");
    String designMd = arts == null ? "" : arts.read(LoopArtifacts.DESIGN).orElse("");
    String tasksMd = arts == null ? "" : arts.read(LoopArtifacts.TASKS).orElse("");
    return switch (stageId) {
      case "f1" -> {
        if (!LoopArtifacts.hasGoalText(goalMd)) {
          yield "缺少目标，请在 goal.md 写下非空目标";
        }
        yield null;
      }
      case "f2" -> {
        if (arts == null || arts.triggerAt().isEmpty()) {
          yield "尚未 Loop Apply（trigger.json 无 at）";
        }
        yield null;
      }
      case "f3" -> {
        SpecStatus spec = specStatus(loop, arts);
        if (!spec.applyReady()) {
          yield spec.gaps().stream().map(SpecStatus.Gap::message).collect(Collectors.joining("；"));
        }
        yield null;
      }
      case "f4" -> null;
      case "f5" -> {
        String verify = arts == null ? "" : arts.read(LoopArtifacts.VERIFY).orElse("");
        if (!LoopArtifacts.verifyAllPass(specMd, verify)) {
          yield "verify.md 未覆盖全部成功标准或存在 fail";
        }
        yield null;
      }
      case "f6" -> {
        String decisions = arts == null ? "" : arts.read(LoopArtifacts.DECISIONS).orElse("");
        if (decisions == null || decisions.isBlank()) {
          yield "decisions.md 为空";
        }
        yield null;
      }
      case "f7" -> {
        String exit = arts == null ? "" : arts.read(LoopArtifacts.EXIT).orElse("");
        if (exit == null || exit.isBlank()) {
          yield "exit.md 为空";
        }
        yield null;
      }
      default -> "未知阶段 " + stageId;
    };
  }

  public static boolean tasksOnStageDone(Loop loop, String stageId) {
    if (loop.getTasks() == null) {
      return true;
    }
    for (Task task : loop.getTasks()) {
      if (stageId.equals(effectiveStage(task)) && !"done".equals(task.getStatus())) {
        return false;
      }
    }
    return true;
  }

  public static boolean cyclic(List<Task> tasks) {
    if (tasks == null || tasks.isEmpty()) {
      return false;
    }
    Map<String, List<String>> adj = new HashMap<>();
    Map<String, Integer> indeg = new HashMap<>();
    Set<String> ids = new HashSet<>();
    for (Task task : tasks) {
      if (task.getId() == null) {
        continue;
      }
      ids.add(task.getId());
      adj.putIfAbsent(task.getId(), new ArrayList<>());
      indeg.putIfAbsent(task.getId(), 0);
    }
    for (Task task : tasks) {
      if (task.getId() == null) {
        continue;
      }
      for (String dep : task.getDependsOn()) {
        if (!ids.contains(dep)) {
          continue;
        }
        adj.computeIfAbsent(dep, k -> new ArrayList<>()).add(task.getId());
        indeg.merge(task.getId(), 1, Integer::sum);
      }
    }
    ArrayDeque<String> q = new ArrayDeque<>();
    for (var e : indeg.entrySet()) {
      if (e.getValue() == 0) {
        q.add(e.getKey());
      }
    }
    int seen = 0;
    while (!q.isEmpty()) {
      String id = q.removeFirst();
      seen++;
      for (String next : adj.getOrDefault(id, List.of())) {
        int n = indeg.merge(next, -1, Integer::sum);
        if (n == 0) {
          q.add(next);
        }
      }
    }
    return seen != ids.size();
  }

  private static boolean citationsOk(String specMd) {
    Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    for (String[] cite : LoopArtifacts.citations(specMd)) {
      Path target = cwd.resolve(cite[0]).normalize();
      if (!target.startsWith(cwd) || !Files.isRegularFile(target)) {
        return false;
      }
      int line;
      try {
        line = Integer.parseInt(cite[1]);
      } catch (NumberFormatException e) {
        return false;
      }
      if (line < 1) {
        return false;
      }
    }
    return true;
  }

  public static int runningSlots(Loop loop) {
    Set<String> occupying = Set.of("running", "stuck");
    int n = 0;
    for (Task task : loop.getTasks()) {
      if (occupying.contains(task.getStatus()) || "human".equals(task.getControl())) {
        n++;
      }
    }
    return n;
  }

  public static Map<String, Task> byId(Loop loop) {
    return loop.getTasks().stream().collect(Collectors.toMap(Task::getId, t -> t, (a, b) -> a));
  }

  public static boolean needsJudgment(Loop loop) {
    if ("human".equals(loop.getMainControl())) {
      return false;
    }
    for (Task task : loop.getTasks()) {
      if ("human".equals(task.getControl())) {
        continue;
      }
      if ("stuck".equals(task.getStatus()) || "failed".equals(task.getStatus())) {
        return true;
      }
    }
    return false;
  }

  public static void requireNotMainBind(Loop loop, String workerId) {
    if (workerId != null && !workerId.isBlank() && Objects.equals(workerId, loop.getMainWorkerId())) {
      throw new IllegalArgumentException("任务不能占用主 agent session");
    }
  }
}
