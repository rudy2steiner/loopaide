package com.loopaide.cli;

import com.fasterxml.jackson.databind.JsonNode;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

@Command(
    name = "loopaide",
    mixinStandardHelpOptions = false,
    sortOptions = false,
    subcommands = {
      LoopaideCli.PlanCmd.class,
      LoopaideCli.TickCmd.class,
      LoopaideCli.ApplyCmd.class,
      LoopaideCli.ContinueCmd.class,
      LoopaideCli.AgentsCmd.class,
      LoopaideCli.MainCmd.class,
      LoopaideCli.AddCmd.class,
      LoopaideCli.AssignCmd.class,
      LoopaideCli.BindCmd.class,
      LoopaideCli.DoneCmd.class,
      LoopaideCli.FailCmd.class,
      LoopaideCli.KickCmd.class,
      LoopaideCli.StatusCmd.class,
      LoopaideCli.LsCmd.class,
      LoopaideCli.DiffCmd.class,
      LoopaideCli.OpenCmd.class,
      LoopaideCli.WatchCmd.class,
      LoopaideCli.UseCmd.class,
      LoopaideCli.ArchiveCmd.class,
      LoopaideCli.AttachCmd.class,
      LoopaideCli.StopCmd.class
    })
public class LoopaideCli implements Callable<Integer> {
  static final String USAGE =
      """
      用法：loopaide [子命令] [参数]

      无子命令时列出所有 loop，不会接入终端。
        loopaide                      列出 loop
        loopaide <loop-id>            切换到该 loop 并接手主 session
        loopaide "<目标>"              等价于 loopaide plan "<目标>"

      子命令：
        plan [--main cursor|codex] [--new] <目标>   让主 agent 拆任务
        tick                                       让主 agent 再判断一轮
        apply                                      Loop Apply：写 trigger 并 kick
        continue <任务> [文本]                      人工续跑任务（不经主 agent）
        agents                                     列出本机发现的 agent
        main <kind>                                更换主 agent 种类
        add <标题>                                 添加任务
        assign <任务> <kind>                       指定执行者
        bind <任务> <workerId>                     绑定 worker
        done <任务>                                标记完成
        fail <任务>                                标记失败
        kick <任务>                                拉起任务
        status                                     当前 loop 状态
        ls                                         列出 loop
        diff [任务]                                打印 git diff
        open [任务] [路径]                         用 Cursor 打开
        watch                                      有变化才打印状态
        use <loop-id>                              切换当前 loop
        archive <loop-id>                          归档
        attach [任务]                              接手已改为 Chat UI（不再提供终端）
        stop                                       停止 daemon

      daemon 地址：http://127.0.0.1:8787
      关终端不会停止 daemon，请用 loopaide stop。""";

  private final CliRuntime rt;
  private final DaemonClient client;

  @Option(names = "--main", paramLabel = "cursor|codex", description = "主 agent 种类")
  String main;

  @Option(names = "--new", description = "新建 loop")
  boolean newLoop;

  @Parameters(arity = "0..*", hidden = true)
  List<String> positional = new ArrayList<>();

  public LoopaideCli() {
    this(CliRuntime.defaults());
  }

  public LoopaideCli(CliRuntime rt) {
    this.rt = rt;
    this.client = new DaemonClient(rt);
  }

  public static int run(String[] args) {
    return run(args, CliRuntime.defaults());
  }

  public static int run(String[] args, CliRuntime rt) {
    if (args != null) {
      for (String a : args) {
        if ("-h".equals(a) || "--help".equals(a)) {
          System.out.println(USAGE);
          return 0;
        }
      }
    }
    LoopaideCli cli = new LoopaideCli(rt);
    CommandLine cmd = new CommandLine(cli);
    cmd.setUnmatchedArgumentsAllowed(true);
    cmd.setExecutionExceptionHandler(
        (ex, commandLine, parseResult) -> {
          Throwable t = ex;
          while (t.getCause() != null && !(t instanceof CliException)) {
            t = t.getCause();
          }
          if (t instanceof CliException ce) {
            System.err.println(ce.getMessage());
            return ce.code;
          }
          String msg = ex.getMessage();
          System.err.println(msg == null || msg.isBlank() ? "失败" : msg);
          return 1;
        });
    cmd.setParameterExceptionHandler(
        (ex, a) -> {
          System.err.println("参数错误。");
          System.err.println();
          System.err.println(USAGE);
          return 2;
        });
    return cmd.execute(args == null ? new String[0] : args);
  }

  @Override
  public Integer call() {
    if (positional == null || positional.isEmpty()) {
      ensure();
      printLoopList(client.get("/api/state"));
      return 0;
    }
    ensure();
    JsonNode state = client.get("/api/state");
    String first = positional.get(0);
    if (isLoopId(state, first)) {
      if (positional.size() > 1) {
        return unknown(first);
      }
      return useAndAttach(first);
    }
    if (!isAsciiIdent(first)) {
      return doPlan(String.join(" ", positional), newLoop, main);
    }
    return unknown(first);
  }

  void ensure() {
    client.ensureDaemon();
  }

  DaemonClient client() {
    return client;
  }

  CliRuntime runtime() {
    return rt;
  }

  int doPlan(String goal, boolean createNew, String mainOpt) {
    if (goal == null || goal.isBlank()) {
      throw new CliException("请提供目标，例如：loopaide plan \"<goal>\"", 2);
    }
    ensure();
    JsonNode state = client.get("/api/state");
    boolean hasLoops = state.path("loops").isArray() && state.path("loops").size() > 0;
    boolean needSelect = createNew || !hasLoops;
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("goal", goal);
    body.put("new", createNew);
    if (mainOpt != null && !mainOpt.isBlank()) {
      body.put("main", resolveMain(mainOpt));
    } else if (needSelect) {
      body.put("main", resolveMain(null));
    }
    printResult(client.post("/api/plan", body));
    return 0;
  }

  String resolveMain(String explicit) {
    JsonNode snap = client.get("/api/agents");
    List<AgentRow> all = parseAgents(snap);
    List<AgentRow> selectable = new ArrayList<>();
    for (AgentRow a : all) {
      if (a.selectableAsMain) {
        selectable.add(a);
      }
    }
    if (explicit != null && !explicit.isBlank()) {
      String want = explicit.trim();
      if (!want.equals("cursor") && !want.equals("codex")) {
        throw new CliException("主 agent 只支持 cursor 或 codex", 2);
      }
      boolean found = false;
      for (AgentRow a : all) {
        if (kindMatches(a.kind, want) && a.available) {
          found = true;
          break;
        }
      }
      if (!found) {
        throw new CliException("未发现主 agent：" + want + "。请安装对应 CLI。", 1);
      }
      return want;
    }
    if (selectable.isEmpty()) {
      throw new CliException("未发现可用的主 agent。请安装 Cursor Agent CLI（agent 或 cursor-agent）或 Codex（codex）。", 1);
    }
    if (selectable.size() == 1) {
      String kind = canonicalKind(selectable.get(0).kind);
      System.out.println("已自动选择主 agent：" + kind);
      return kind;
    }
    if (!rt.tty) {
      throw new CliException("发现多个主 agent，请指定 --main cursor 或 --main codex", 2);
    }
    System.out.println("请选择主 agent：");
    for (int i = 0; i < selectable.size(); i++) {
      AgentRow a = selectable.get(i);
      System.out.println("  " + (i + 1) + ") " + canonicalKind(a.kind) + "  (" + a.bin + ")");
    }
    System.out.print("输入编号：");
    System.out.flush();
    String line = rt.readLine == null ? null : rt.readLine.get();
    if (line == null || line.isBlank()) {
      throw new CliException("未选择主 agent", 2);
    }
    try {
      int n = Integer.parseInt(line.trim());
      if (n < 1 || n > selectable.size()) {
        throw new NumberFormatException();
      }
      return canonicalKind(selectable.get(n - 1).kind);
    } catch (NumberFormatException e) {
      throw new CliException("无效的编号", 2);
    }
  }

  int useAndAttach(String id) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("id", id);
    client.post("/api/use", body);
    System.out.println("已切换到 loop " + id);
    return attachMain();
  }

  int attachMain() {
    return attach(null);
  }

  int attach(String taskId) {
    Map<String, Object> body = new LinkedHashMap<>();
    if (taskId == null || taskId.isBlank()) {
      body.put("target", "main");
    } else {
      body.put("taskId", taskId);
    }
    try {
      client.post("/api/attach", body);
    } catch (CliException e) {
      System.err.println(e.getMessage());
      return e.code;
    }
    System.out.println("尚未实现终端转发");
    return 0;
  }

  void printLoopList(JsonNode state) {
    JsonNode loops = state.path("loops");
    if (!loops.isArray() || loops.isEmpty()) {
      System.out.println("还没有 loop。请执行：loopaide plan \"<goal>\"");
      return;
    }
    String current = state.path("currentLoopId").asText("");
    System.out.println("id        状态      主agent   目标");
    for (JsonNode loop : loops) {
      String id = loop.path("id").asText("");
      String mark = id.equals(current) || loop.path("current").asBoolean(false) ? "*" : " ";
      String pty = ptyLive(loop) ? "  [PTY活]" : "";
      System.out.printf(
          "%s %-8s %-8s %-8s %s%s%n",
          mark,
          id,
          loop.path("status").asText(""),
          loop.path("mainAgent").asText(""),
          loop.path("goal").asText(""),
          pty);
    }
  }

  void printStatus(JsonNode state) {
    JsonNode loop = currentLoop(state);
    if (loop == null) {
      System.out.println("没有活动 loop。请执行：loopaide plan \"<goal>\"");
      return;
    }
    printOneLoop(loop, true);
    if (!loop.path("applyReady").asBoolean(true) || loop.path("gaps").isArray() && loop.path("gaps").size() > 0) {
      JsonNode gaps = loop.path("gaps");
      if (gaps.isArray() && gaps.size() > 0) {
        System.out.println();
        System.out.println("缺口：");
        for (JsonNode g : gaps) {
          String msg = g.path("message").asText(g.path("code").asText(""));
          if (!msg.isBlank()) {
            System.out.println("  " + msg);
          }
        }
      }
    }
    JsonNode tasks = loop.path("tasks");
    if (tasks.isArray() && tasks.size() > 0) {
      System.out.println();
      System.out.println("任务：");
      for (JsonNode t : tasks) {
        System.out.printf(
            "  %s  %s  %s  %s  worker=%s  lastEvent=%s%n",
            t.path("id").asText(""),
            t.path("status").asText(""),
            t.path("assignee").asText(""),
            t.path("title").asText(""),
            blankDash(t.path("workerId").asText("")),
            blankDash(t.path("lastEvent").asText("")));
      }
    }
    JsonNode workers = state.path("workers");
    if (workers.isObject() && workers.size() > 0) {
      System.out.println();
      System.out.println("workers：");
      workers
          .fields()
          .forEachRemaining(e -> System.out.println("  " + e.getKey() + "  " + summarize(e.getValue())));
    }
  }

  void printAgents(JsonNode snap) {
    List<AgentRow> rows = parseAgents(snap);
    if (rows.isEmpty()) {
      System.out.println("未发现已注册的 agent CLI。请安装 agent（Cursor）或 codex。");
    } else {
      System.out.println("本机 agent：");
      for (AgentRow a : rows) {
        String avail = a.available ? "可用" : "不可用";
        String sel = a.selectableAsMain ? "  可选主 agent" : "";
        System.out.println("  " + canonicalKind(a.kind) + "  " + avail + "  " + a.bin + sel);
      }
    }
    String mainAgent = snap.path("mainAgent").asText("");
    if (mainAgent.isBlank()) {
      JsonNode state;
      try {
        state = client.get("/api/state");
        JsonNode loop = currentLoop(state);
        if (loop != null) {
          mainAgent = loop.path("mainAgent").asText("");
        }
      } catch (RuntimeException ignored) {
        // agents 在没有 loop 时仍可用
      }
    }
    if (!mainAgent.isBlank()) {
      System.out.println("当前主 agent：" + mainAgent);
    }
  }

  void printResult(JsonNode n) {
    if (n == null || n.isMissingNode() || (n.isObject() && n.isEmpty())) {
      System.out.println("完成");
      return;
    }
    JsonNode loop = n.has("id") && n.has("goal") ? n : n.path("loop");
    if (loop.isObject() && loop.has("id")) {
      printOneLoop(loop, false);
      JsonNode tasks = loop.path("tasks");
      if (tasks.isArray() && tasks.size() > 0) {
        System.out.println("任务：");
        for (JsonNode t : tasks) {
          System.out.printf(
              "  %s  %s  %s%n", t.path("id").asText(""), t.path("status").asText(""), t.path("title").asText(""));
        }
      }
      String notes = loop.path("notes").asText("");
      if (!notes.isBlank()) {
        System.out.println("说明：" + notes);
      }
      return;
    }
    if (n.has("loops")) {
      printLoopList(n);
      return;
    }
    System.out.println("完成");
  }

  void watch() {
    ensure();
    String lastHash = null;
    int ticks = 0;
    while (rt.watchMaxTicks < 0 || ticks < rt.watchMaxTicks) {
      ticks++;
      try {
        client.post("/api/watch", Map.of());
      } catch (CliException ignored) {
        // daemon 可能用定时 pump，没有 /api/watch 时仍轮询 /api/state
      }
      JsonNode state = client.get("/api/state");
      String hash = state.toString();
      if (!hash.equals(lastHash)) {
        printStatus(state);
        lastHash = hash;
      }
      if (rt.watchMaxTicks >= 0 && ticks >= rt.watchMaxTicks) {
        break;
      }
      try {
        Thread.sleep(Math.max(0L, rt.watchIntervalMs));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
  }

  private void printOneLoop(JsonNode loop, boolean detailed) {
    System.out.println("loop " + loop.path("id").asText(""));
    System.out.println("目标：" + loop.path("goal").asText(""));
    System.out.println("状态：" + loop.path("status").asText(""));
    System.out.println("主 agent：" + loop.path("mainAgent").asText(""));
    if (detailed) {
      String worker = loop.path("mainWorkerId").asText("");
      if (!worker.isBlank()) {
        System.out.println("主 session：" + worker);
      }
      System.out.println("主控制：" + loop.path("mainControl").asText("harness"));
    }
  }

  private static JsonNode currentLoop(JsonNode state) {
    String current = state.path("currentLoopId").asText("");
    JsonNode loops = state.path("loops");
    if (!loops.isArray()) {
      return null;
    }
    if (!current.isBlank()) {
      for (JsonNode loop : loops) {
        if (current.equals(loop.path("id").asText())) {
          return loop;
        }
      }
    }
    for (JsonNode loop : loops) {
      if (loop.path("current").asBoolean(false)) {
        return loop;
      }
    }
    return loops.size() == 1 ? loops.get(0) : null;
  }

  private static boolean isLoopId(JsonNode state, String id) {
    JsonNode loops = state.path("loops");
    if (!loops.isArray()) {
      return false;
    }
    for (JsonNode loop : loops) {
      if (id.equals(loop.path("id").asText())) {
        return true;
      }
    }
    return false;
  }

  private static boolean ptyLive(JsonNode loop) {
    if (loop.path("ptyLive").asBoolean(false) || loop.path("mainPtyLive").asBoolean(false)) {
      return true;
    }
    return "live".equals(loop.path("pty").asText(""));
  }

  private static boolean isAsciiIdent(String s) {
    if (s == null || s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c > 127) {
        return false;
      }
      if (!(Character.isLetterOrDigit(c) || c == '-' || c == '_')) {
        return false;
      }
    }
    return true;
  }

  private static int unknown(String name) {
    System.err.println("未知命令：" + name);
    System.err.println();
    System.err.println(USAGE);
    return 2;
  }

  private static List<AgentRow> parseAgents(JsonNode snap) {
    JsonNode arr = agentArray(snap);
    List<AgentRow> out = new ArrayList<>();
    if (arr == null) {
      return out;
    }
    for (JsonNode n : arr) {
      String kind = n.path("kind").asText("");
      if (kind.isBlank()) {
        continue;
      }
      String bin = n.path("bin").asText(n.path("binary").asText(""));
      boolean available =
          n.has("available")
              ? n.path("available").asBoolean(false)
              : !n.has("discovered") || n.path("discovered").asBoolean(false);
      boolean selectable =
          n.has("selectableAsMain") ? n.path("selectableAsMain").asBoolean(false) : available;
      if (!available) {
        selectable = false;
      }
      out.add(new AgentRow(kind, bin, available, selectable));
    }
    return out;
  }

  private static JsonNode agentArray(JsonNode snap) {
    if (snap == null || snap.isMissingNode()) {
      return null;
    }
    if (snap.isArray()) {
      return snap;
    }
    for (String field : new String[] {"agents", "subAgents", "discovered"}) {
      JsonNode n = snap.path(field);
      if (n.isArray()) {
        return n;
      }
    }
    return null;
  }

  private static boolean kindMatches(String kind, String want) {
    String c = canonicalKind(kind);
    return c.equals(want) || kind.equals(want);
  }

  private static String canonicalKind(String kind) {
    if (kind == null) {
      return "";
    }
    if (kind.endsWith("cursor") || kind.equals("cli-cursor")) {
      return "cursor";
    }
    if (kind.endsWith("codex") || kind.equals("cli-codex")) {
      return "codex";
    }
    return kind;
  }

  private static String blankDash(String s) {
    return s == null || s.isBlank() ? "-" : s;
  }

  private static String summarize(JsonNode n) {
    if (n == null || n.isNull()) {
      return "-";
    }
    if (n.isTextual() || n.isNumber() || n.isBoolean()) {
      return n.asText();
    }
    if (n.isArray()) {
      return n.size() + " 项";
    }
    if (n.has("id")) {
      return n.path("id").asText();
    }
    return n.toString();
  }

  private record AgentRow(String kind, String bin, boolean available, boolean selectableAsMain) {}

  @Command(name = "plan", description = "让主 agent 拆任务")
  static class PlanCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Option(names = "--main", paramLabel = "cursor|codex")
    String main;

    @Option(names = "--new")
    boolean newLoop;

    @Parameters(arity = "1..*", paramLabel = "<目标>")
    List<String> goal;

    @Override
    public Integer call() {
      return parent.doPlan(String.join(" ", goal), newLoop, main);
    }
  }

  @Command(name = "apply", description = "Loop Apply")
  static class ApplyCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.ensure();
      parent.printResult(parent.client().post("/api/apply", Map.of()));
      return 0;
    }
  }

  @Command(name = "tick", description = "让主 agent 再判断一轮")
  static class TickCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.ensure();
      parent.printResult(parent.client().post("/api/tick", Map.of()));
      return 0;
    }
  }

  @Command(name = "continue", description = "人工续跑任务")
  static class ContinueCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Parameters(index = "1..*", arity = "0..*", paramLabel = "[文本]")
    List<String> text;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("taskId", taskId);
      body.put("prompt", text == null || text.isEmpty() ? "" : String.join(" ", text));
      parent.printResult(parent.client().post("/api/continue", body));
      return 0;
    }
  }

  @Command(name = "agents", description = "列出本机发现的 agent")
  static class AgentsCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.ensure();
      parent.printAgents(parent.client().get("/api/agents"));
      return 0;
    }
  }

  @Command(name = "main", description = "更换主 agent 种类")
  static class MainCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<kind>")
    String kind;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("kind", kind);
      parent.printResult(parent.client().post("/api/main", body));
      return 0;
    }
  }

  @Command(name = "add", description = "添加任务")
  static class AddCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(arity = "1..*", paramLabel = "<标题>")
    List<String> title;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("title", String.join(" ", title));
      parent.printResult(parent.client().post("/api/add", body));
      return 0;
    }
  }

  @Command(name = "assign", description = "指定执行者")
  static class AssignCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Parameters(index = "1", paramLabel = "<kind>")
    String assignee;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("taskId", taskId);
      body.put("assignee", assignee);
      parent.printResult(parent.client().post("/api/assign", body));
      return 0;
    }
  }

  @Command(name = "bind", description = "绑定 worker")
  static class BindCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Parameters(index = "1", paramLabel = "<workerId>")
    String workerId;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("taskId", taskId);
      body.put("workerId", workerId);
      parent.printResult(parent.client().post("/api/bind", body));
      return 0;
    }
  }

  @Command(name = "done", description = "标记完成")
  static class DoneCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Override
    public Integer call() {
      return parent.postTask("done", taskId);
    }
  }

  @Command(name = "fail", description = "标记失败")
  static class FailCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Override
    public Integer call() {
      return parent.postTask("fail", taskId);
    }
  }

  @Command(name = "kick", description = "拉起任务")
  static class KickCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<任务>")
    String taskId;

    @Override
    public Integer call() {
      return parent.postTask("kick", taskId);
    }
  }

  @Command(name = "status", description = "当前 loop 状态")
  static class StatusCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.ensure();
      parent.printStatus(parent.client().get("/api/state"));
      return 0;
    }
  }

  @Command(name = "ls", description = "列出 loop")
  static class LsCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.ensure();
      parent.printLoopList(parent.client().get("/api/state"));
      return 0;
    }
  }

  @Command(name = "diff", description = "打印 git diff")
  static class DiffCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(arity = "0..1", paramLabel = "[任务]")
    String taskId;

    @Override
    public Integer call() {
      parent.ensure();
      String out = parent.client().changes(taskId);
      if (!out.isBlank()) {
        System.out.println(out);
      }
      return 0;
    }
  }

  @Command(name = "open", description = "用 Cursor 打开")
  static class OpenCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(arity = "0..2", paramLabel = "[任务] [路径]")
    List<String> args;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      if (args != null && !args.isEmpty()) {
        body.put("taskId", args.get(0));
        if (args.size() > 1) {
          body.put("path", args.get(1));
        }
      }
      parent.client().post("/api/open", body);
      System.out.println("已请求在 Cursor 打开");
      return 0;
    }
  }

  @Command(name = "watch", description = "有变化才打印状态")
  static class WatchCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      parent.watch();
      return 0;
    }
  }

  @Command(name = "use", description = "切换当前 loop")
  static class UseCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<loop-id>")
    String id;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("id", id);
      parent.client().post("/api/use", body);
      System.out.println("已切换到 loop " + id);
      return 0;
    }
  }

  @Command(name = "archive", description = "归档")
  static class ArchiveCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(index = "0", paramLabel = "<loop-id>")
    String id;

    @Override
    public Integer call() {
      parent.ensure();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("id", id);
      parent.client().post("/api/archive", body);
      System.out.println("已归档 loop " + id);
      return 0;
    }
  }

  @Command(name = "attach", description = "接手终端")
  static class AttachCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Parameters(arity = "0..1", paramLabel = "[任务]")
    String taskId;

    @Override
    public Integer call() {
      parent.ensure();
      return parent.attach(taskId);
    }
  }

  @Command(name = "stop", description = "停止 daemon")
  static class StopCmd implements Callable<Integer> {
    @ParentCommand LoopaideCli parent;

    @Override
    public Integer call() {
      return parent.client().stop();
    }
  }

  private int postTask(String api, String taskId) {
    ensure();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("taskId", taskId);
    printResult(client.post("/api/" + api, body));
    return 0;
  }
}
