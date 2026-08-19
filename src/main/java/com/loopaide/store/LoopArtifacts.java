package com.loopaide.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public class LoopArtifacts {
  public static final String GOAL = "goal.md";
  public static final String SPEC = "spec.md";
  public static final String DESIGN = "design.md";
  public static final String TASKS = "tasks.md";
  public static final String TRIGGER = "trigger.json";
  public static final String VERIFY = "verify.md";
  public static final String DECISIONS = "decisions.md";
  public static final String EXIT = "exit.md";

  private static final Set<String> NAMES =
      Set.of(GOAL, SPEC, DESIGN, TASKS, TRIGGER, VERIFY, DECISIONS, EXIT);

  private static final Pattern CRITERIA_HEADING =
      Pattern.compile(
          "(?i)^\\s*(?:#{1,6}\\s*)?(?:成功标准|验收标准|acceptance criteria|success criteria|criteria)\\s*[:：]?\\s*$");
  private static final Pattern CRITERION_ID =
      Pattern.compile("(?:^|\\n)\\s*(?:[-*]\\s*)?(?:\\*\\*)?(C\\d+)(?:\\*\\*)?\\s*[:：.]");
  private static final Pattern EXIT_NEXT = Pattern.compile("(?i)\\bnext\\s*:\\s*(f1|f3)\\b");
  private static final Pattern CITE_PATH =
      Pattern.compile("(?<![\\w./])([A-Za-z0-9_./-]+\\.[A-Za-z0-9]+):(\\d+)");

  private final Path dir;
  private final ObjectMapper mapper;

  public LoopArtifacts(Path dir) {
    this(dir, new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT));
  }

  LoopArtifacts(Path dir, ObjectMapper mapper) {
    this.dir = dir;
    this.mapper = mapper;
  }

  public Path dir() {
    return dir;
  }

  public Optional<String> read(String name) {
    Path file = resolve(name);
    if (!Files.exists(file)) {
      return Optional.empty();
    }
    try {
      return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new StoreException("读取产物失败", e);
    }
  }

  public void write(String name, String text) {
    Path file = resolve(name);
    try {
      Files.createDirectories(file.getParent());
      Files.writeString(file, text == null ? "" : text, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new StoreException("写入产物失败", e);
    }
  }

  public boolean exists(String name) {
    return Files.exists(resolve(name));
  }

  public void writeGoalLine(String goal) {
    String line = goal == null ? "" : goal.strip();
    write(GOAL, line.isEmpty() ? "" : line + "\n");
  }

  public void writeTrigger(String kind, String at, String by) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("kind", kind);
    if (at != null && !at.isBlank()) {
      body.put("at", at);
    }
    if (by != null && !by.isBlank()) {
      body.put("by", by);
    }
    try {
      write(TRIGGER, mapper.writeValueAsString(body) + "\n");
    } catch (IOException e) {
      throw new StoreException("写入 trigger 失败", e);
    }
  }

  public Optional<String> triggerAt() {
    Optional<String> raw = read(TRIGGER);
    if (raw.isEmpty()) {
      return Optional.empty();
    }
    try {
      String at = mapper.readTree(raw.get()).path("at").asText("");
      return at.isBlank() ? Optional.empty() : Optional.of(at);
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  public static String formatTasks(List<Task> tasks) {
    if (tasks == null || tasks.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (Task task : tasks) {
      if (!sb.isEmpty()) {
        sb.append('\n');
      }
      String id = task.getId() == null ? "" : task.getId();
      String title = task.getTitle() == null ? "" : task.getTitle();
      sb.append("## ").append(id);
      if (!title.isBlank()) {
        sb.append(' ').append(title);
      }
      sb.append('\n');
      String stage = task.getStage() == null || task.getStage().isBlank() ? "f4" : task.getStage();
      sb.append("- stage: ").append(stage).append('\n');
      sb.append("- assignee: ").append(nullToEmpty(task.getAssignee())).append('\n');
      sb.append("- dependsOn: ").append(joinDepends(task.getDependsOn())).append('\n');
      sb.append("- prompt:\n");
      String prompt = task.getPrompt() == null ? "" : task.getPrompt();
      if (!prompt.isBlank()) {
        for (String line : prompt.split("\n", -1)) {
          sb.append("  ").append(line).append('\n');
        }
      }
    }
    return sb.toString();
  }

  public static TasksParse tryParseTasks(String md) {
    if (md == null || md.isBlank()) {
      return TasksParse.ok(List.of());
    }
    if (!md.contains("##")) {
      return TasksParse.unparseable();
    }
    try {
      List<Task> tasks = parseTasks(md);
      if (tasks.isEmpty()) {
        return TasksParse.unparseable();
      }
      return TasksParse.ok(tasks);
    } catch (RuntimeException e) {
      return TasksParse.unparseable();
    }
  }

  public static List<Task> parseTasks(String md) {
    List<Task> out = new ArrayList<>();
    if (md == null || md.isBlank()) {
      return out;
    }
    Task current = null;
    boolean inPrompt = false;
    StringBuilder prompt = new StringBuilder();
    for (String line : md.split("\n", -1)) {
      if (line.startsWith("## ")) {
        flushTask(current, prompt, out);
        current = new Task();
        prompt.setLength(0);
        inPrompt = false;
        String rest = line.substring(3).strip();
        int sp = rest.indexOf(' ');
        if (sp < 0) {
          current.setId(rest);
          current.setTitle("");
        } else {
          current.setId(rest.substring(0, sp));
          current.setTitle(rest.substring(sp + 1).strip());
        }
        if (current.getId().isBlank()) {
          throw new StoreException("tasks.md 无法解析");
        }
        current.setStage("f4");
        continue;
      }
      if (current == null) {
        continue;
      }
      String trimmed = line.strip();
      if (trimmed.startsWith("- stage:")) {
        inPrompt = false;
        String stage = trimmed.substring("- stage:".length()).strip();
        current.setStage(stage.isBlank() ? "f4" : stage);
      } else if (trimmed.startsWith("- assignee:")) {
        inPrompt = false;
        current.setAssignee(trimmed.substring("- assignee:".length()).strip());
      } else if (trimmed.startsWith("- dependsOn:")) {
        inPrompt = false;
        current.setDependsOn(parseDepends(trimmed.substring("- dependsOn:".length()).strip()));
      } else if (trimmed.startsWith("- prompt:")) {
        inPrompt = true;
        prompt.setLength(0);
        String after = trimmed.substring("- prompt:".length()).strip();
        if (!after.isEmpty()) {
          prompt.append(after);
        }
      } else if (inPrompt) {
        String body = line.startsWith("  ") ? line.substring(2) : line;
        if (!prompt.isEmpty()) {
          prompt.append('\n');
        }
        prompt.append(body);
      }
    }
    flushTask(current, prompt, out);
    return out;
  }

  public static String formatSpec(List<String> ids, List<String> texts, List<String> cites) {
    StringBuilder sb = new StringBuilder("## 成功标准\n");
    int n = ids == null ? 0 : ids.size();
    for (int i = 0; i < n; i++) {
      String id = ids.get(i);
      String text = texts == null || i >= texts.size() ? "" : texts.get(i);
      String cite = cites == null || i >= cites.size() ? "" : cites.get(i);
      sb.append("- ").append(id == null || id.isBlank() ? "C" + (i + 1) : id).append(": ").append(text);
      if (cite != null && !cite.isBlank()) {
        sb.append(" (").append(cite).append(")");
      }
      sb.append('\n');
    }
    return sb.toString();
  }

  public static boolean hasGoalText(String goalMd) {
    return goalMd != null && !goalMd.strip().isEmpty();
  }

  public static boolean hasCriteria(String specMd) {
    if (specMd == null || specMd.isBlank()) {
      return false;
    }
    if (!criterionIds(specMd).isEmpty()) {
      return true;
    }
    for (String line : specMd.split("\n")) {
      String t = line.strip();
      if ((t.startsWith("- ") || t.startsWith("* ")) && t.length() > 2) {
        String body = t.substring(2).strip();
        if (!body.isEmpty() && !CRITERIA_HEADING.matcher(t).matches()) {
          return true;
        }
      }
    }
    return false;
  }

  public static List<String> criterionIds(String specMd) {
    List<String> ids = new ArrayList<>();
    if (specMd == null || specMd.isBlank()) {
      return ids;
    }
    var m = CRITERION_ID.matcher(specMd);
    while (m.find()) {
      ids.add(m.group(1));
    }
    return ids;
  }

  public static boolean noActDeclared(String designMd) {
    return designMd != null && designMd.contains("无需 Act");
  }

  public static Optional<String> exitNext(String exitMd) {
    if (exitMd == null || exitMd.isBlank()) {
      return Optional.empty();
    }
    var m = EXIT_NEXT.matcher(exitMd);
    return m.find() ? Optional.of(m.group(1).toLowerCase()) : Optional.empty();
  }

  public static boolean verifyAllPass(String specMd, String verifyMd) {
    if (verifyMd == null || verifyMd.isBlank()) {
      return false;
    }
    List<String> ids = criterionIds(specMd);
    if (ids.isEmpty()) {
      return false;
    }
    String lower = verifyMd.toLowerCase();
    for (String id : ids) {
      boolean pass = false;
      boolean fail = false;
      for (String line : verifyMd.split("\n")) {
        if (!line.contains(id)) {
          continue;
        }
        String l = line.toLowerCase();
        if (l.contains("fail")) {
          fail = true;
        }
        if (l.contains("pass")) {
          pass = true;
        }
      }
      if (fail || !pass) {
        return false;
      }
      if (!lower.contains(id.toLowerCase())) {
        return false;
      }
    }
    return true;
  }

  public static List<String[]> citations(String specMd) {
    List<String[]> out = new ArrayList<>();
    if (specMd == null || specMd.isBlank()) {
      return out;
    }
    var m = CITE_PATH.matcher(specMd);
    while (m.find()) {
      out.add(new String[] {m.group(1), m.group(2)});
    }
    return out;
  }

  public record TasksParse(boolean ok, List<Task> tasks) {
    public static TasksParse ok(List<Task> tasks) {
      return new TasksParse(true, tasks == null ? List.of() : tasks);
    }

    public static TasksParse unparseable() {
      return new TasksParse(false, List.of());
    }
  }

  void migrate(Loop loop, boolean legacy) {
    try {
      Files.createDirectories(dir);
      if (!exists(GOAL) && loop.getGoal() != null && !loop.getGoal().isBlank()) {
        writeGoalLine(loop.getGoal());
      }
      splitCriteriaIfNeeded();
      Path discover = dir.resolve("discover.md");
      Path design = dir.resolve(DESIGN);
      if (Files.exists(discover) && !Files.exists(design)) {
        Files.move(discover, design, StandardCopyOption.ATOMIC_MOVE);
      }
      if (!exists(TASKS) && loop.getTasks() != null && !loop.getTasks().isEmpty()) {
        write(TASKS, formatTasks(loop.getTasks()));
      }
      if (legacy
          && loop.getGoal() != null
          && !loop.getGoal().isBlank()
          && !Files.exists(dir.resolve(TRIGGER))) {
        String at =
            loop.getCreatedAt() != null && !loop.getCreatedAt().isBlank()
                ? loop.getCreatedAt()
                : Instant.now().toString();
        writeTrigger("manual", at, "migrate");
      }
    } catch (IOException e) {
      throw new StoreException("迁移产物失败", e);
    }
  }

  private void splitCriteriaIfNeeded() {
    if (exists(SPEC)) {
      return;
    }
    String goal = read(GOAL).orElse("");
    if (goal.isBlank()) {
      return;
    }
    String[] lines = goal.split("\n", -1);
    int splitAt = -1;
    for (int i = 0; i < lines.length; i++) {
      if (CRITERIA_HEADING.matcher(lines[i]).matches()) {
        splitAt = i;
        break;
      }
    }
    if (splitAt < 0) {
      for (int i = 0; i < lines.length; i++) {
        if (lines[i].trim().matches("^-?\\s*C\\d+[:：.].*")) {
          splitAt = i;
          break;
        }
      }
    }
    if (splitAt < 0) {
      return;
    }
    String newGoal = String.join("\n", Arrays.copyOf(lines, splitAt)).stripTrailing();
    String spec = String.join("\n", Arrays.copyOfRange(lines, splitAt, lines.length)).strip();
    if (spec.isBlank()) {
      return;
    }
    write(GOAL, newGoal.isEmpty() ? "" : newGoal + "\n");
    write(SPEC, spec + "\n");
  }

  private Path resolve(String name) {
    if (name == null || !NAMES.contains(name)) {
      throw new StoreException("不允许的产物: " + name);
    }
    Path base = dir.toAbsolutePath().normalize();
    Path target = base.resolve(name).normalize();
    if (!target.startsWith(base)) {
      throw new StoreException("不允许的产物: " + name);
    }
    return target;
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static String joinDepends(List<String> dependsOn) {
    if (dependsOn == null || dependsOn.isEmpty()) {
      return "";
    }
    return String.join(", ", dependsOn);
  }

  private static void flushTask(Task current, StringBuilder prompt, List<Task> out) {
    if (current == null) {
      return;
    }
    current.setPrompt(prompt.toString().stripTrailing());
    out.add(current);
  }

  private static List<String> parseDepends(String raw) {
    if (raw == null || raw.isBlank()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (String part : raw.split("[,，]")) {
      String id = part.strip();
      if (!id.isEmpty()) {
        out.add(id);
      }
    }
    return out;
  }
}
