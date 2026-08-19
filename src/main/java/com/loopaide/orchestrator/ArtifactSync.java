package com.loopaide.orchestrator;

import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Task;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Synchronizes agent-edited Markdown declarations into runtime state. */
final class ArtifactSync {
  private static final List<String> MARKDOWN =
      List.of(
          LoopArtifacts.GOAL,
          LoopArtifacts.SPEC,
          LoopArtifacts.DESIGN,
          LoopArtifacts.TASKS,
          LoopArtifacts.VERIFY,
          LoopArtifacts.DECISIONS,
          LoopArtifacts.EXIT);

  private final LoopArtifacts artifacts;

  ArtifactSync(LoopArtifacts artifacts) {
    this.artifacts = artifacts;
  }

  Snapshot snapshot() {
    Map<String, String> contents = new LinkedHashMap<>();
    for (String name : MARKDOWN) {
      contents.put(name, artifacts.read(name).orElse(""));
    }
    return new Snapshot(contents);
  }

  Result synchronize(Loop loop, Snapshot beforeFiles) {
    return synchronize(loop, beforeFiles, snapshot());
  }

  Result synchronize(Loop loop, Snapshot beforeFiles, Snapshot files) {
    Map<String, String> beforePrompts = taskPrompts(loop.getTasks());
    Map<String, TaskSnapshot> beforeTasks = taskSnapshots(loop.getTasks());
    Set<String> beforeIds = new LinkedHashSet<>(beforePrompts.keySet());
    String diskGoal = firstMeaningfulLine(files.content(LoopArtifacts.GOAL));
    boolean goalStateChanged = !diskGoal.equals(normalize(loop.getGoal()));
    loop.setGoal(diskGoal);

    SpecStatus status = validate(loop, files);
    List<SpecStatus.Gap> gaps = new ArrayList<>(status.gaps());
    if (status.applyReady()) {
      reconcileTasks(loop, LoopArtifacts.tryParseTasks(files.content(LoopArtifacts.TASKS)).tasks(), gaps);
    }
    SpecStatus resultStatus = new SpecStatus(gaps.isEmpty(), List.copyOf(gaps));
    Map<String, String> afterPrompts = taskPrompts(loop.getTasks());
    Set<String> newIds = new LinkedHashSet<>(afterPrompts.keySet());
    newIds.removeAll(beforeIds);
    boolean goalFileChanged =
        beforeFiles != null
            && !beforeFiles.content(LoopArtifacts.GOAL).equals(files.content(LoopArtifacts.GOAL));
    boolean specChanged =
        beforeFiles != null
            && !beforeFiles.content(LoopArtifacts.SPEC).equals(files.content(LoopArtifacts.SPEC));
    return new Result(
        resultStatus,
        files,
        goalStateChanged || goalFileChanged,
        specChanged,
        beforePrompts,
        afterPrompts,
        beforeTasks,
        taskSnapshots(loop.getTasks()),
        newIds);
  }

  private SpecStatus validate(Loop loop, Snapshot files) {
    String tasksMd = files.content(LoopArtifacts.TASKS);
    SpecStatus base = LoopStatus.specStatus(loop, files::content);
    List<SpecStatus.Gap> gaps = new ArrayList<>(base.gaps());
    LoopArtifacts.TasksParse parsed = LoopArtifacts.tryParseTasks(tasksMd);
    if (parsed.ok() && hasDuplicateIds(parsed.tasks())) {
      gaps.add(new SpecStatus.Gap("duplicate_task_id", "tasks.md 存在重复任务 id"));
    }
    return new SpecStatus(gaps.isEmpty(), List.copyOf(gaps));
  }

  private static boolean hasDuplicateIds(List<Task> tasks) {
    Set<String> ids = new LinkedHashSet<>();
    for (Task task : tasks) {
      if (!ids.add(task.getId())) {
        return true;
      }
    }
    return false;
  }

  private static void reconcileTasks(
      Loop loop, List<Task> declared, List<SpecStatus.Gap> gaps) {
    Map<String, Task> existing = new LinkedHashMap<>();
    for (Task task : loop.getTasks()) {
      existing.putIfAbsent(task.getId(), task);
    }
    List<Task> reconciled = new ArrayList<>();
    for (Task declaration : declared) {
      Task runtime = existing.remove(declaration.getId());
      if (runtime == null) {
        runtime = newRuntimeTask(declaration, loop.getWorkspace());
      } else {
        copyStructure(declaration, runtime);
      }
      reconciled.add(runtime);
    }
    List<String> protectedIds = new ArrayList<>();
    for (Task omitted : existing.values()) {
      if (neverStarted(omitted)) {
        continue;
      }
      reconciled.add(omitted);
      protectedIds.add(omitted.getId());
    }
    if (!protectedIds.isEmpty()) {
      gaps.add(
          new SpecStatus.Gap(
              "task_removal_conflict",
              "tasks.md 省略了已有运行历史的任务，已保留：" + String.join(", ", protectedIds)));
    }
    loop.setTasks(reconciled);
  }

  private static Task newRuntimeTask(Task declaration, String workspace) {
    Task task = new Task();
    task.setId(declaration.getId());
    copyStructure(declaration, task);
    task.setCwd(workspace);
    task.setStatus("pending");
    task.setControl("harness");
    task.setUpdatedAt(Instant.now().toString());
    return task;
  }

  private static void copyStructure(Task source, Task target) {
    target.setTitle(source.getTitle());
    target.setStage(source.getStage());
    target.setAssignee(source.getAssignee());
    target.setDependsOn(new ArrayList<>(source.getDependsOn()));
    target.setPrompt(source.getPrompt());
  }

  private static boolean neverStarted(Task task) {
    return "pending".equals(task.getStatus())
        && (task.getWorkerId() == null || task.getWorkerId().isBlank())
        && task.getPid() == null;
  }

  private static Map<String, String> taskPrompts(List<Task> tasks) {
    Map<String, String> prompts = new LinkedHashMap<>();
    if (tasks != null) {
      for (Task task : tasks) {
        prompts.put(task.getId(), task.getPrompt() == null ? "" : task.getPrompt());
      }
    }
    return Collections.unmodifiableMap(prompts);
  }

  private static Map<String, TaskSnapshot> taskSnapshots(List<Task> tasks) {
    Map<String, TaskSnapshot> snapshots = new LinkedHashMap<>();
    if (tasks != null) {
      for (Task task : tasks) {
        snapshots.put(task.getId(), new TaskSnapshot(task.getStatus(), task.getWorkerId()));
      }
    }
    return Collections.unmodifiableMap(snapshots);
  }

  private static String firstMeaningfulLine(String text) {
    if (text == null || text.isBlank()) {
      return "";
    }
    for (String line : text.split("\n", -1)) {
      String value = line.strip();
      if (!value.isEmpty()) {
        return value;
      }
    }
    return "";
  }

  private static String normalize(String text) {
    return text == null ? "" : text.strip();
  }

  record Snapshot(Map<String, String> contents) {
    Snapshot {
      contents =
          Collections.unmodifiableMap(
              new LinkedHashMap<>(contents == null ? Map.of() : contents));
    }

    String content(String name) {
      return contents.getOrDefault(name, "");
    }
  }

  record Result(
      SpecStatus status,
      Snapshot files,
      boolean goalChanged,
      boolean specChanged,
      Map<String, String> beforeTaskPrompts,
      Map<String, String> afterTaskPrompts,
      Map<String, TaskSnapshot> beforeTaskSnapshots,
      Map<String, TaskSnapshot> afterTaskSnapshots,
      Set<String> newTaskIds) {
    Result {
      beforeTaskPrompts = Map.copyOf(beforeTaskPrompts);
      afterTaskPrompts = Map.copyOf(afterTaskPrompts);
      beforeTaskSnapshots = Map.copyOf(beforeTaskSnapshots);
      afterTaskSnapshots = Map.copyOf(afterTaskSnapshots);
      newTaskIds = Set.copyOf(newTaskIds);
    }
  }

  record TaskSnapshot(String status, String workerId) {}
}
