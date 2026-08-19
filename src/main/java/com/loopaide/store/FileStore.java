package com.loopaide.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

@Component
public class FileStore implements Store {
  private static final ObjectMapper EVENTS = new ObjectMapper();
  private final Path home;
  private final Path workspace;
  private final ObjectMapper mapper;
  private final ReentrantLock mutex = new ReentrantLock();

  public FileStore() {
    this(
        defaultHome(),
        Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize());
  }

  public FileStore(Path home) {
    this(home, home);
  }

  public FileStore(Path home, Path workspace) {
    this.home = home;
    this.workspace = workspace.toAbsolutePath().normalize();
    this.mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
  }

  public static Path defaultHome() {
    String override = System.getenv("LOOP_HOME");
    if (override != null && !override.isBlank()) {
      return Path.of(override);
    }
    Path home = Path.of(System.getProperty("user.home"), ".loopaide");
    Path legacy = Path.of(System.getProperty("user.home"), ".loop");
    if (!Files.isDirectory(home) && Files.isDirectory(legacy)) {
      return legacy;
    }
    return home;
  }

  public Path home() {
    return home;
  }

  @Override
  public List<Loop> listLoops() {
    mutex.lock();
    try {
      Index index = readIndex();
      List<Loop> out = new ArrayList<>();
      for (String id : index.loopIds) {
        getUnlocked(id).ifPresent(out::add);
      }
      return out;
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public Optional<Loop> get(String id) {
    mutex.lock();
    try {
      return getUnlocked(id);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public void put(Loop loop) {
    mutex.lock();
    try {
      withLock(
          () -> {
            getUnlocked(loop.getId())
                .ifPresent(
                    existing -> {
                      keepTaskProgress(existing, loop);
                      if (!Stage.isSeven(loop.getStages()) && Stage.isSeven(existing.getStages())) {
                        loop.setStages(existing.getStages());
                      }
                      if (loop.getRound() <= 0 && existing.getRound() > 0) {
                        loop.setRound(existing.getRound());
                      }
                    });
            backfillModel(loop);
            relocateToTaskCwd(loop);
            writeLoop(loop);
          });
    } catch (IOException e) {
      throw new StoreException("写入 loop 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public Loop create(
      String goal,
      String mainAgent,
      String mainKind,
      String mainAgentBin,
      String defaultSubAgent) {
    return createInternal(
        shortId(), goal, workspace, mainAgent, mainKind, mainAgentBin, defaultSubAgent, false);
  }

  @Override
  public Loop create(
      String name,
      String goal,
      String workspace,
      String mainAgent,
      String mainKind,
      String mainAgentBin,
      String defaultSubAgent) {
    if (name == null
        || !name.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")
        || name.matches("[0-9a-f]+")) {
      throw new StoreException("Loop name 仅支持有意义的 kebab-case，例如 domain-watch");
    }
    if (workspace == null || workspace.isBlank()) {
      throw new StoreException("请选择工作区");
    }
    Path root = Path.of(workspace).toAbsolutePath().normalize();
    if (!Files.isDirectory(root)) {
      throw new StoreException("工作区不是有效目录: " + workspace);
    }
    return createInternal(name, goal, root, mainAgent, mainKind, mainAgentBin, defaultSubAgent, true);
  }

  private Loop createInternal(
      String id,
      String goal,
      Path root,
      String mainAgent,
      String mainKind,
      String mainAgentBin,
      String defaultSubAgent,
      boolean named) {
    mutex.lock();
    try {
      Loop loop = new Loop();
      loop.setId(id);
      loop.setGoal(goal);
      loop.setWorkspace(named ? root.toString() : "");
      loop.setCreatedAt(Instant.now().toString());
      loop.setStatus("running");
      loop.setMainAgent(mainAgent);
      loop.setMainKind(mainKind);
      loop.setMainAgentBin(mainAgentBin);
      loop.setDefaultSubAgent(defaultSubAgent);
      loop.setMaxRunning(4);
      loop.setRound(1);
      loop.setStages(Stage.sevenPending());
      withLock(
          () -> {
            Index index = readIndexUnlocked();
            if (named && index.loopRoots.containsKey(loop.getId())) {
              throw new StoreException("Loop name 已存在: " + loop.getId());
            }
            Path dir = loopsRoot(root).resolve(loop.getId());
            if (named && Files.exists(dir)) {
              throw new StoreException("Loop name 已存在: " + loop.getId());
            }
            writeLoopAt(loop, dir);
            new LoopArtifacts(dir, mapper).writeGoalLine(goal);
            index.loopIds.add(loop.getId());
            index.currentLoopId = loop.getId();
            index.loopRoots.put(loop.getId(), root.toString());
            writeIndex(index);
          });
      return loop;
    } catch (IOException e) {
      throw new StoreException("创建 loop 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public void archive(String id) {
    mutex.lock();
    try {
      withLock(
          () -> {
            Path src = loopDir(id);
            if (!Files.isDirectory(src)) {
              throw new StoreException("找不到 loop " + id);
            }
            Path dest = home.resolve("archive").resolve(Instant.now().toString().replace(":", "") + "-" + id);
            Files.createDirectories(dest.getParent());
            Files.move(src, dest, StandardCopyOption.ATOMIC_MOVE);
            Index index = readIndexUnlocked();
            index.loopIds.remove(id);
            if (id.equals(index.currentLoopId)) {
              index.currentLoopId = index.loopIds.isEmpty() ? "" : index.loopIds.getLast();
            }
            writeIndex(index);
          });
    } catch (IOException e) {
      throw new StoreException("归档失败", e);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public Optional<String> currentId() {
    mutex.lock();
    try {
      String id = readIndex().currentLoopId;
      return id == null || id.isBlank() ? Optional.empty() : Optional.of(id);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public void use(String id) {
    mutex.lock();
    try {
      withLock(
          () -> {
            if (getUnlocked(id).isEmpty()) {
              throw new StoreException("找不到 loop " + id);
            }
            Index index = readIndexUnlocked();
            index.currentLoopId = id;
            writeIndex(index);
          });
    } catch (IOException e) {
      throw new StoreException("切换 loop 失败", e);
    } finally {
      mutex.unlock();
    }
  }

  public LoopArtifacts artifacts(String loopId) {
    return new LoopArtifacts(loopDir(loopId), mapper);
  }

  @Override
  public void appendChat(String loopId, String jsonLine) {
    appendLine(loopDir(loopId).resolve("chat.jsonl"), jsonLine);
  }

  @Override
  public List<String> readChat(String loopId) {
    Path file = loopDir(loopId).resolve("chat.jsonl");
    if (!Files.exists(file)) {
      return List.of();
    }
    try {
      return Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new StoreException("读取对话失败", e);
    }
  }

  @Override
  public void appendLog(String loopId, String workerKey, String ndjsonLine) {
    Path dir = loopDir(loopId).resolve("logs");
    try {
      Files.createDirectories(dir);
    } catch (IOException e) {
      throw new StoreException("创建日志目录失败", e);
    }
    appendLine(dir.resolve(workerKey + ".ndjson"), ndjsonLine);
  }

  @Override
  public List<String> readLog(String loopId, String workerKey) {
    if (workerKey == null || workerKey.isBlank() || workerKey.indexOf('/') >= 0 || workerKey.indexOf('\\') >= 0) {
      return List.of();
    }
    Path file = loopDir(loopId).resolve("logs").resolve(workerKey + ".ndjson");
    if (!Files.exists(file)) {
      return List.of();
    }
    try {
      return Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new StoreException("读取日志失败", e);
    }
  }

  @Override
  public void appendEvent(String loopId, String taskId, String jsonLine) {
    mutex.lock();
    try {
      Path file = eventFile(loopId, taskId);
      Files.createDirectories(file.getParent());
      long sequence = Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8).size() + 1 : 1;
      JsonNode parsed = EVENTS.readTree(jsonLine == null || jsonLine.isBlank() ? "{}" : jsonLine);
      if (!(parsed instanceof com.fasterxml.jackson.databind.node.ObjectNode obj)) {
        throw new StoreException("事件必须是 JSON 对象");
      }
      obj.put("sequence", sequence);
      String suffix = EVENTS.writeValueAsString(obj) + "\n";
      Files.writeString(
          file, suffix, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (IOException e) {
      throw new StoreException("追加事件失败", e);
    } finally {
      mutex.unlock();
    }
  }

  @Override
  public List<String> readEvents(String loopId, String taskId) {
    Path file;
    try {
      file = eventFile(loopId, taskId);
    } catch (StoreException e) {
      return List.of();
    }
    if (!Files.exists(file)) {
      return List.of();
    }
    try {
      return Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new StoreException("读取事件失败", e);
    }
  }

  private Path eventFile(String loopId, String taskId) {
    if (!safeEventKey(taskId)) {
      throw new StoreException("非法事件任务 id");
    }
    Path events = loopDir(loopId).resolve("events");
    if ("main".equals(taskId)) {
      return events.resolve("main.ndjson");
    }
    return events.resolve("tasks").resolve(taskId + ".ndjson");
  }

  private static boolean safeEventKey(String taskId) {
    return taskId != null
        && !taskId.isBlank()
        && taskId.indexOf('/') < 0
        && taskId.indexOf('\\') < 0
        && taskId.indexOf("..") < 0;
  }

  private Optional<Loop> getUnlocked(String id) {
    Path file = loopDir(id).resolve("state.json");
    if (!Files.exists(file)) {
      return Optional.empty();
    }
    try {
      JsonNode raw = mapper.readTree(file.toFile());
      Loop loop = mapper.treeToValue(raw, Loop.class);
      boolean legacy = !hasSevenStages(raw);
      boolean dirty = backfillModel(loop);
      if (legacy) {
        dirty = true;
        markLegacyStagesDone(loop);
      }
      new LoopArtifacts(loopDir(id), mapper).migrate(loop, legacy);
      if (clearStaleBeforeTrigger(loop, loopDir(id))) {
        dirty = true;
      }
      relocateToTaskCwd(loop);
      rememberWorkspace(id);
      if (dirty) {
        writeLoop(loop);
      }
      return Optional.of(loop);
    } catch (IOException e) {
      throw new StoreException("读取 loop 失败", e);
    }
  }

  private static boolean backfillModel(Loop loop) {
    boolean dirty = false;
    if (loop.getRound() <= 0) {
      loop.setRound(1);
      dirty = true;
    }
    if (!Stage.isSeven(loop.getStages())) {
      loop.setStages(Stage.sevenPending());
      dirty = true;
    }
    if (loop.getTasks() != null) {
      for (Task task : loop.getTasks()) {
        if (task.getStage() == null || task.getStage().isBlank()) {
          task.setStage("f4");
          dirty = true;
        }
      }
    }
    return dirty;
  }

  private boolean clearStaleBeforeTrigger(Loop loop, Path dir) {
    if (new LoopArtifacts(dir, mapper).triggerAt().isPresent() || loop.getStages() == null) {
      return false;
    }
    boolean dirty = false;
    for (Stage stage : loop.getStages()) {
      if (stage != null && stage.isStale()) {
        stage.setStale(false);
        dirty = true;
      }
    }
    return dirty;
  }

  private static void markLegacyStagesDone(Loop loop) {
    if (loop.getGoal() == null || loop.getGoal().isBlank() || !Stage.isSeven(loop.getStages())) {
      return;
    }
    for (String id : List.of("f1", "f2", "f3")) {
      for (Stage stage : loop.getStages()) {
        if (id.equals(stage.getId())) {
          stage.setStatus("done");
          stage.setStale(false);
        }
      }
    }
  }

  private static boolean hasSevenStages(JsonNode raw) {
    JsonNode stages = raw.get("stages");
    return stages != null && stages.isArray() && stages.size() == 7;
  }

  private Index readIndex() {
    try {
      return readIndexUnlocked();
    } catch (IOException e) {
      throw new StoreException("读取 index 失败", e);
    }
  }

  private Index readIndexUnlocked() throws IOException {
    Path file = home.resolve("index.json");
    if (!Files.exists(file)) {
      Index empty = new Index();
      empty.version = 1;
      empty.currentLoopId = "";
      empty.loopIds = new ArrayList<>();
      empty.loopRoots = new LinkedHashMap<>();
      return empty;
    }
    Index index = mapper.readValue(file.toFile(), Index.class);
    if (index.loopIds == null) {
      index.loopIds = new ArrayList<>();
    }
    if (index.loopRoots == null) {
      index.loopRoots = new LinkedHashMap<>();
    }
    return index;
  }

  private static void keepTaskProgress(Loop existing, Loop incoming) {
    if (existing.getTasks() == null || incoming.getTasks() == null) {
      return;
    }
    Map<String, Task> byIncoming = new LinkedHashMap<>();
    for (Task task : incoming.getTasks()) {
      if (task.getId() != null) {
        byIncoming.put(task.getId(), task);
      }
    }
    for (Task old : existing.getTasks()) {
      Task neu = byIncoming.get(old.getId());
      if (neu == null) {
        continue;
      }
      if ("user".equals(neu.getLastEvent()) || "main".equals(neu.getLastEvent())) {
        continue;
      }
      boolean oldTerm = "done".equals(old.getStatus()) || "failed".equals(old.getStatus());
      boolean newTerm = "done".equals(neu.getStatus()) || "failed".equals(neu.getStatus());
      if (oldTerm && !newTerm) {
        neu.setStatus(old.getStatus());
        if (old.getLastEvent() != null) {
          neu.setLastEvent(old.getLastEvent());
        }
        if (old.getWorkerId() != null && !old.getWorkerId().isBlank()) {
          neu.setWorkerId(old.getWorkerId());
        }
        if (old.getPid() != null) {
          neu.setPid(old.getPid());
        }
      }
    }
  }

  private void writeLoop(Loop loop) throws IOException {
    writeLoopAt(loop, loopDir(loop.getId()));
  }

  private void writeLoopAt(Loop loop, Path dir) throws IOException {
    Files.createDirectories(dir.resolve("logs"));
    atomicWrite(dir.resolve("state.json"), mapper.writeValueAsBytes(loop));
  }

  private void writeIndex(Index index) throws IOException {
    Files.createDirectories(home);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("version", 1);
    body.put("currentLoopId", index.currentLoopId == null ? "" : index.currentLoopId);
    body.put("loopIds", index.loopIds);
    body.put("loopRoots", index.loopRoots);
    atomicWrite(home.resolve("index.json"), mapper.writeValueAsBytes(body));
  }

  private void atomicWrite(Path target, byte[] bytes) throws IOException {
    Files.createDirectories(target.getParent());
    Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
    Files.write(tmp, bytes);
    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  private void appendLine(Path file, String line) {
    mutex.lock();
    try {
      Files.createDirectories(file.getParent());
      String suffix = line.endsWith("\n") ? line : line + "\n";
      Files.writeString(file, suffix, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (IOException e) {
      throw new StoreException("追加失败", e);
    } finally {
      mutex.unlock();
    }
  }

  static Path loopsRoot(Path workspace) {
    return workspace.resolve("loopspec").resolve("loops");
  }

  private Path loopDir(String id) {
    try {
      return migrateLoopDir(id);
    } catch (IOException e) {
      throw new StoreException("迁移 loop 目录失败", e);
    }
  }

  private Path migrateLoopDir(String id) throws IOException {
    Path dest = loopsRoot(workspaceRootUnlocked(id)).resolve(id);
    Path found = existingLoopDir(id, dest);
    if (found != null && !found.equals(dest)) {
      Files.createDirectories(dest.getParent());
      if (!Files.exists(dest)) {
        Files.move(found, dest);
        deleteEmpty(found.getParent());
      }
    }
    return dest;
  }

  private Path existingLoopDir(String id, Path dest) {
    Path[] candidates =
        new Path[] {dest, loopsRoot(home).resolve(id), home.resolve("loops").resolve(id)};
    for (Path path : candidates) {
      if (Files.isDirectory(path)) {
        return path;
      }
    }
    return null;
  }

  private Path workspaceRootUnlocked(String id) throws IOException {
    String recorded = readIndexUnlocked().loopRoots.get(id);
    if (recorded != null && !recorded.isBlank()) {
      return Path.of(recorded).toAbsolutePath().normalize();
    }
    return workspace;
  }

  private void relocateToTaskCwd(Loop loop) throws IOException {
    Path cwd = firstTaskCwd(loop);
    if (cwd == null) {
      return;
    }
    Index index = readIndexUnlocked();
    String prev = index.loopRoots.get(loop.getId());
    if (cwd.toString().equals(prev)) {
      return;
    }
    Path from = loopDir(loop.getId());
    index.loopRoots.put(loop.getId(), cwd.toString());
    writeIndex(index);
    Path to = loopsRoot(cwd).resolve(loop.getId());
    if (Files.isDirectory(from) && !from.equals(to) && !Files.exists(to)) {
      Files.createDirectories(to.getParent());
      Files.move(from, to);
      deleteEmpty(from.getParent());
    }
  }

  private void rememberWorkspace(String id) throws IOException {
    Index index = readIndexUnlocked();
    if (index.loopRoots.containsKey(id)) {
      return;
    }
    index.loopRoots.put(id, workspace.toString());
    writeIndex(index);
  }

  private static Path firstTaskCwd(Loop loop) {
    if (loop.getTasks() == null) {
      return null;
    }
    for (Task task : loop.getTasks()) {
      if (task.getCwd() != null && !task.getCwd().isBlank()) {
        return Path.of(task.getCwd()).toAbsolutePath().normalize();
      }
    }
    return null;
  }

  private static void deleteEmpty(Path dir) {
    if (dir == null || !Files.isDirectory(dir)) {
      return;
    }
    try (var stream = Files.list(dir)) {
      if (stream.findAny().isEmpty()) {
        Files.deleteIfExists(dir);
      }
    } catch (IOException ignored) {
      /* best-effort */
    }
  }

  private void withLock(IORunnable action) throws IOException {
    Files.createDirectories(home);
    Path lockFile = home.resolve("index.lock");
    try (RandomAccessFile raf = new RandomAccessFile(lockFile.toFile(), "rw");
        FileChannel channel = raf.getChannel();
        FileLock ignored = channel.lock()) {
      action.run();
    }
  }

  private static String shortId() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  public static final class Index {
    public int version = 1;
    public String currentLoopId = "";
    public List<String> loopIds = new ArrayList<>();
    public Map<String, String> loopRoots = new LinkedHashMap<>();
  }

  @FunctionalInterface
  private interface IORunnable {
    void run() throws IOException;
  }
}
