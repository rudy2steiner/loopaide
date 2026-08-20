package com.loopaide.daemon;

import com.loopaide.orchestrator.LoopService;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.store.Loop;
import com.loopaide.store.LoopArtifacts;
import com.loopaide.store.Store;
import com.loopaide.store.Task;
import com.loopaide.workers.ChatDisplayEvent;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.StreamReader;
import com.loopaide.workers.SubAgentRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ApiController.class)
class DaemonApiTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @MockBean Store store;
  @MockBean SessionStore sessions;
  @MockBean SubAgentRegistry subs;
  @MockBean MainAgentRegistry mains;
  @MockBean PtyHub ptyHub;
  @MockBean CursorOpener opener;
  @MockBean NativeDirectoryPicker directoryPicker;
  @MockBean LoopService loops;
  @MockBean StreamReader streamReader;

  @BeforeEach
  void stubs() {
    when(store.listLoops()).thenReturn(List.of());
    when(store.currentId()).thenReturn(Optional.empty());
    when(subs.all()).thenReturn(List.of());
    when(mains.all()).thenReturn(List.of());
    when(ptyHub.isLive(any())).thenReturn(false);
    when(store.readLog(any(), any())).thenReturn(List.of());
  }

  @Test
  void stateHasRequiredKeys() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of(loop.getId()));
    when(store.listLoops()).thenReturn(List.of(loop));

    mvc.perform(get("/api/state"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.currentLoopId").value("a1"))
        .andExpect(jsonPath("$.loops").isArray())
        .andExpect(jsonPath("$.loops[0].mainAgent").value("cursor"))
        .andExpect(jsonPath("$.loops[0].mainControl").value("harness"))
        .andExpect(jsonPath("$.loops[0].tasks[0].control").value("harness"))
        .andExpect(jsonPath("$.loops[0].stages").isArray())
        .andExpect(jsonPath("$.loops[0].currentStage").value("f1"))
        .andExpect(jsonPath("$.loops[0].round").value(1))
        .andExpect(jsonPath("$.loops[0].applyReady").isBoolean())
        .andExpect(jsonPath("$.loops[0].gaps").isArray())
        .andExpect(jsonPath("$.workers.cursor").isArray())
        .andExpect(jsonPath("$.workers.codex").isArray());
  }

  @Test
  void agentsFromRegistries() throws Exception {
    mvc.perform(get("/api/agents"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.subAgents").isArray())
        .andExpect(jsonPath("$.mainAgents").isArray());
  }

  @Test
  void planRequiresGoalInChinese() throws Exception {
    assertChinese4xx(postJson("/api/plan", "{}"));
  }

  @Test
  void newPlanRequiresNameWorkspaceAndMain() throws Exception {
    assertChinese4xx(
        postJson(
            "/api/plan",
            "{\"new\":true,\"goal\":\"巡检域名\",\"workspace\":\"/tmp\",\"main\":\"cursor\"}"));
    assertChinese4xx(
        postJson(
            "/api/plan",
            "{\"new\":true,\"name\":\"domain-watch\",\"goal\":\"巡检域名\",\"main\":\"cursor\"}"));
    assertChinese4xx(
        postJson(
            "/api/plan",
            "{\"new\":true,\"name\":\"domain-watch\",\"goal\":\"巡检域名\",\"workspace\":\"/tmp\"}"));
  }

  @Test
  void newPlanPassesNameWorkspaceAndMain() throws Exception {
    Loop loop = sampleLoop();
    loop.setId("domain-watch");
    when(loops.plan("domain-watch", "巡检域名", "/tmp", true, "cursor")).thenReturn(loop);

    mvc.perform(
            post("/api/plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"new":true,"name":"domain-watch","goal":"巡检域名","workspace":"/tmp","main":"cursor"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("domain-watch"));
    verify(loops).plan("domain-watch", "巡检域名", "/tmp", true, "cursor");
  }

  @Test
  void directoriesListsFoldersOnly(@TempDir Path tmp) throws Exception {
    Files.createDirectories(tmp.resolve("alpha"));
    Files.createDirectories(tmp.resolve(".hidden"));
    Files.writeString(tmp.resolve("readme.txt"), "x");

    mvc.perform(get("/api/directories").param("path", tmp.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.path").value(tmp.toAbsolutePath().normalize().toString()))
        .andExpect(jsonPath("$.parent").isString())
        .andExpect(jsonPath("$.directories.length()").value(1))
        .andExpect(jsonPath("$.directories[0].name").value("alpha"));
  }

  @Test
  void nativeDirectoryPickerUsesTheCurrentWorkspace() throws Exception {
    when(directoryPicker.pick("/tmp/current"))
        .thenReturn(new NativeDirectoryPicker.PickResult("/tmp/selected", false));

    mvc.perform(
            post("/api/directories/pick")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\":\"/tmp/current\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.path").value("/tmp/selected"))
        .andExpect(jsonPath("$.cancelled").value(false));
    verify(directoryPicker).pick("/tmp/current");
  }

  @Test
  void addRequiresTitle() throws Exception {
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(sampleLoop()));
    assertChinese4xx(postJson("/api/add", "{}"));
  }

  @Test
  void changesWorksWithCwd(@TempDir Path tmp) throws Exception {
    Path repo = tmp.resolve("repo");
    Files.createDirectories(repo);
    git(repo, "init", "--initial-branch=main");
    git(repo, "config", "user.email", "t@t.t");
    git(repo, "config", "user.name", "t");
    Files.writeString(repo.resolve("A.java"), "one\n");
    git(repo, "add", "A.java");
    git(repo, "commit", "-m", "init");
    Files.writeString(repo.resolve("A.java"), "two\n");

    mvc.perform(get("/api/changes").param("cwd", repo.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.files").isArray())
        .andExpect(jsonPath("$.diff").isString());
  }

  @Test
  void logsReturnsTranscriptEvents() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(store.readLog("a1", "t1"))
        .thenReturn(
            List.of(
                "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}}"));
    mvc.perform(get("/api/logs").param("taskId", "t1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerKey").value("t1"))
        .andExpect(jsonPath("$.events[0].role").value("assistant"))
        .andExpect(jsonPath("$.events[0].text").value("hello"))
        .andExpect(jsonPath("$.activity").value(""));
  }

  @Test
  void mainLogsRestoreAskQuestionFromAgentNdjson() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(store.readChat("a1"))
        .thenReturn(
            List.of(
                "{\"role\":\"user\",\"text\":\"做可视化\",\"at\":\"2026-08-19T00:00:00Z\"}",
                "{\"role\":\"assistant\",\"text\":\"请确认范围\",\"at\":\"2026-08-19T00:00:08Z\"}"));
    when(store.readLog("a1", "main"))
        .thenReturn(
            List.of(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"做可视化\"}]}}",
                "{\"type\":\"interaction_query\",\"subtype\":\"request\",\"query_type\":\"askQuestionInteractionQuery\",\"query\":{\"askQuestionInteractionQuery\":{\"args\":{\"questions\":[{\"id\":\"viz_scope\",\"prompt\":\"你希望可视化哪些内容？\",\"options\":[{\"id\":\"dag\",\"label\":\"任务 DAG\"}]}]},\"toolCallId\":\"c-ask\"}}}"));

    mvc.perform(get("/api/logs").param("target", "main").param("loopId", "a1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerKey").value("main"))
        .andExpect(jsonPath("$.events[1].role").value("tool"))
        .andExpect(jsonPath("$.events[1].tool").value("askQuestion"))
        .andExpect(jsonPath("$.events[1].callId").value("c-ask"))
        .andExpect(jsonPath("$.events[1].text").value("你希望可视化哪些内容？"))
        .andExpect(jsonPath("$.events[1].questions[0].id").value("viz_scope"));
  }

  @Test
  void logsIncludeToolCardsAndActivityFromParser() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(store.readLog("a1", "t1"))
        .thenReturn(
            List.of(
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}]}}",
                "{\"type\":\"assistant\",\"timestamp_ms\":1710000000000,\"model_call_id\":\"dup\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}]}}",
                "{\"type\":\"tool_call\",\"subtype\":\"completed\",\"call_id\":\"c-read\",\"tool_call\":{\"readToolCall\":{\"args\":{\"path\":\"src/Auth.java\"},\"result\":{\"success\":{\"content\":\"SECRET_FILE_BODY\",\"totalLines\":54}}}}}"));
    MvcResult result =
        mvc.perform(get("/api/logs").param("taskId", "t1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.activity").value("Reading src/Auth.java"))
            .andExpect(jsonPath("$.events[0].role").value("assistant"))
            .andExpect(jsonPath("$.events[0].text").value("hi"))
            .andExpect(jsonPath("$.events[1].role").value("tool"))
            .andExpect(jsonPath("$.events[1].path").value("src/Auth.java"))
            .andExpect(jsonPath("$.events[1].totalLines").value(54))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertFalse(body.contains("SECRET_FILE_BODY"));
    assertTrue(body.split("\"role\":\"assistant\"").length <= 2);
  }

  @Test
  void chatStreamHidesSupervisorJsonAndReportsPersistedArtifacts(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    LoopArtifacts arts = new LoopArtifacts(tmp.resolve("loops").resolve("a1"));
    when(store.artifacts("a1")).thenReturn(arts);
    AtomicBoolean userPersisted = new AtomicBoolean();
    AtomicBoolean persistedBeforeExecution = new AtomicBoolean();
    doAnswer(
            inv -> {
              if (inv.<String>getArgument(1).contains("\"role\":\"user\"")) {
                userPersisted.set(true);
              }
              return null;
            })
        .when(store)
        .appendChat(eq("a1"), any());
    AtomicReference<StreamReader.DisplayListener> listener = new AtomicReference<>();
    when(streamReader.onDisplay(any()))
        .thenAnswer(
            inv -> {
              listener.set(inv.getArgument(0));
              return (AutoCloseable) () -> {};
            });
    when(loops.chat(eq("a1"), eq("hi"), nullable(String.class), nullable(String.class)))
        .thenAnswer(
            inv -> {
              persistedBeforeExecution.set(userPersisted.get());
              StreamReader.DisplayListener sink = listener.get();
              sink.onDisplay(
                  "a1",
                  "main",
                  new ChatDisplayEvent(
                      "assistant",
                      null,
                      null,
                      null,
                      null,
                      "{\"goal\":\"e2e-smoke\",\"tasks\":[{\"id\":\"t1\"}]}"));
              sink.onDisplay(
                  "a1",
                  "main",
                  new ChatDisplayEvent(
                      "tool.started",
                      "c-prompt",
                      "read",
                      "/workspace/src/main/resources/prompts/loop-spec.txt",
                      null,
                      null));
              sink.onDisplay(
                  "a1",
                  "main",
                  new ChatDisplayEvent("tool.started", "c-read", "read", "src/Auth.java", null, null));
              arts.write("goal.md", "e2e-smoke\n");
              arts.write("spec.md", "- C1: chat 不显示内部 JSON\n");
              return "已更新目标与成功标准";
            });

    MvcResult started =
        mvc.perform(
                post("/api/chat/stream")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .content("{\"message\":\"hi\"}"))
            .andExpect(request().asyncStarted())
            .andReturn();
    MvcResult done = mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn();
    String body = new String(done.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    assertTrue(persistedBeforeExecution.get(), "user timestamp must be persisted before agent execution");
    assertFalse(body.contains("{\"goal\":\"e2e-smoke\""));
    assertTrue(body.contains("已更新目标与成功标准"));
    assertTrue(body.contains("event:tool"));
    assertTrue(body.contains("src/Auth.java"));
    assertFalse(body.contains("loop-spec.txt"));
    assertTrue(body.contains("loopspec/loops/a1/goal.md"));
    assertTrue(body.contains("loopspec/loops/a1/spec.md"));
    assertTrue(body.contains("event:activity"));
  }

  @Test
  void chatPersistsPlainTextAndReportsGapsWithoutJournalNdjson(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().clear();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    LoopArtifacts arts = new LoopArtifacts(tmp.resolve("loops").resolve("a1"));
    when(store.artifacts("a1")).thenReturn(arts);
    when(loops.chat(eq("a1"), eq("先写目标"), nullable(String.class), nullable(String.class))).thenReturn("先把目标写清楚");

    String body =
        mvc.perform(
                post("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"message\":\"先写目标\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assistantText").value("先把目标写清楚"))
            .andExpect(jsonPath("$.files").isEmpty())
            .andExpect(jsonPath("$.gaps[0].code").value("missing_goal"))
            .andExpect(jsonPath("$.gaps[0].message").value("缺少目标，请在 goal.md 写下非空目标"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertFalse(body.contains("events/main.ndjson"));
    assertFalse(body.contains("\"event\":\"input\""));
    assertFalse(body.contains("\"sequence\""));
    assertFalse(body.contains("state.json"));
  }

  @Test
  void chatStreamSendsGapNoticeAfterPlainAssistantText(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().clear();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    LoopArtifacts arts = new LoopArtifacts(tmp.resolve("loops").resolve("a1"));
    when(store.artifacts("a1")).thenReturn(arts);
    when(loops.chat(eq("a1"), eq("缺标准"), nullable(String.class), nullable(String.class))).thenReturn("还差成功标准");

    MvcResult started =
        mvc.perform(
                post("/api/chat/stream")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .content("{\"message\":\"缺标准\"}"))
            .andExpect(request().asyncStarted())
            .andReturn();
    String body =
        new String(
            mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(),
            StandardCharsets.UTF_8);
    assertTrue(body.contains("还差成功标准"));
    assertFalse(body.contains("仍缺："));
    assertFalse(body.contains("缺少成功标准"));
    assertFalse(body.contains("{\"code\":\"missing_criteria\""));
    assertFalse(body.contains("events/main.ndjson"));
    assertFalse(body.contains("\"event\":\"assistant\""));
  }

  @Test
  void bindRequiresWorkerId() throws Exception {
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(sampleLoop()));
    assertChinese4xx(postJson("/api/bind", "{\"taskId\":\"t1\"}"));
  }

  @Test
  void chatRequiresMessage() throws Exception {
    assertChinese4xx(postJson("/api/chat", "{}"));
  }

  @Test
  void chatForwardsComposerModeAndModel() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.chat(eq("a1"), eq("只解释"), eq("ask"), eq("composer-2"))).thenReturn("只读说明");

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"只解释\",\"mode\":\"ask\",\"model\":\"composer-2\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assistantText").value("只读说明"));

    verify(loops).chat(eq("a1"), eq("只解释"), eq("ask"), eq("composer-2"));
  }

  @Test
  void firstChatOnEmptyStoreReturnsExactMainReply() throws Exception {
    when(loops.planAndReply("jo", false, null)).thenReturn("Did you mean jo?");

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"jo\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assistantText").value("Did you mean jo?"));
  }

  @Test
  void openRequiresTaskId() throws Exception {
    assertChinese4xx(postJson("/api/open", "{}"));
  }

  @Test
  void planNewCallsLoopService() throws Exception {
    Loop loop = sampleLoop();
    loop.setId("login-tests");
    when(loops.plan(eq("login-tests"), eq("补测试"), eq("/tmp"), eq(true), eq("cursor")))
        .thenReturn(loop);
    mvc.perform(
            post("/api/plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"login-tests\",\"goal\":\"补测试\",\"workspace\":\"/tmp\",\"new\":true,\"main\":\"cursor\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("login-tests"))
        .andExpect(jsonPath("$.goal").value("补测试"));
    verify(loops).plan("login-tests", "补测试", "/tmp", true, "cursor");
  }

  @Test
  void watchCallsLoopService() throws Exception {
    mvc.perform(post("/api/watch").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.loops").isArray());
    verify(loops).watchOnce();
  }

  @Test
  void attachReturns410ChineseWithoutPty() throws Exception {
    assertChinese4xx(
        mvc.perform(post("/api/attach").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isGone())
            .andReturn());
    org.mockito.Mockito.verify(ptyHub, org.mockito.Mockito.never()).resolve(any(), any(), any());
    org.mockito.Mockito.verify(ptyHub, org.mockito.Mockito.never()).ensure(any(), any());
  }

  @Test
  void applyCallsLoopService() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.apply("a1")).thenReturn(loop);
    mvc.perform(post("/api/apply").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isOk());
    verify(loops).apply("a1");
  }

  @Test
  void getStageArtifactReturnsNameAndText(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    LoopArtifacts arts =
        new LoopArtifacts(tmp.resolve("loops").resolve("a1"));
    arts.write("goal.md", "补登录\n");
    arts.write("spec.md", "- C1: 能登录\n");
    when(store.artifacts("a1")).thenReturn(arts);

    mvc.perform(get("/api/stage/artifact").param("name", "goal.md"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("goal.md"))
        .andExpect(jsonPath("$.text").value("补登录\n"));
    mvc.perform(get("/api/stage/artifact").param("name", "spec.md"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("spec.md"))
        .andExpect(jsonPath("$.text").value("- C1: 能登录\n"));
    mvc.perform(get("/api/stage/artifact").param("name", "verify.md"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("verify.md"))
        .andExpect(jsonPath("$.text").value(""));
  }

  @Test
  void specStatusReturnsGaps() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.specStatus("a1"))
        .thenReturn(
            new com.loopaide.orchestrator.SpecStatus(
                false,
                List.of(new com.loopaide.orchestrator.SpecStatus.Gap("missing_criteria", "缺少成功标准"))));
    mvc.perform(get("/api/spec/status"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applyReady").value(false))
        .andExpect(jsonPath("$.gaps[0].code").value("missing_criteria"))
        .andExpect(jsonPath("$.gaps[0].message").value("缺少成功标准"));
  }

  @Test
  void addCallsLoopService() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.addTask("a1", "补登录测试", null)).thenReturn(loop);
    mvc.perform(
            post("/api/add")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"补登录测试\"}"))
        .andExpect(status().isOk());
    verify(loops).addTask("a1", "补登录测试", null);
  }

  @Test
  void changesListsGitFiles(@TempDir Path tmp) throws Exception {
    Path repo = tmp.resolve("repo");
    Files.createDirectories(repo);
    git(repo, "init", "--initial-branch=main");
    git(repo, "config", "user.email", "t@t.t");
    git(repo, "config", "user.name", "t");
    Files.writeString(repo.resolve("A.java"), "one\n");
    git(repo, "add", "A.java");
    git(repo, "commit", "-m", "init");
    Files.writeString(repo.resolve("A.java"), "two\n");

    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(repo.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/changes").param("taskId", "t1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.files").isArray())
        .andExpect(jsonPath("$.diff").isString());
  }

  @Test
  void changesFileReturnsHeadAndWorktree(@TempDir Path tmp) throws Exception {
    Path repo = tmp.resolve("repo");
    Files.createDirectories(repo);
    git(repo, "init", "--initial-branch=main");
    git(repo, "config", "user.email", "t@t.t");
    git(repo, "config", "user.name", "t");
    Files.writeString(repo.resolve("A.java"), "one\n");
    git(repo, "add", "A.java");
    git(repo, "commit", "-m", "init");
    Files.writeString(repo.resolve("A.java"), "two\n");

    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(repo.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/changes").param("taskId", "t1").param("path", "A.java"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.path").value("A.java"))
        .andExpect(jsonPath("$.original").value("one\n"))
        .andExpect(jsonPath("$.modified").value("two\n"));
  }

  @Test
  void changesFileEscapeIsChinese4xx(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    assertChinese4xx(mvc.perform(get("/api/changes").param("taskId", "t1").param("path", "../secret")).andReturn());
  }

  @Test
  void filesListsOneLevel(@TempDir Path tmp) throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    Files.writeString(tmp.resolve("README.md"), "hi\n");
    Files.createDirectories(tmp.resolve("node_modules/pkg"));
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/files"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.entries").isArray())
        .andExpect(jsonPath("$.entries[0].name").value("src"))
        .andExpect(jsonPath("$.entries[0].dir").value(true))
        .andExpect(jsonPath("$.entries[1].name").value("README.md"))
        .andExpect(jsonPath("$.entries[1].dir").value(false));
  }

  @Test
  void filesSearchFindsNestedJava(@TempDir Path tmp) throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    Files.writeString(tmp.resolve("src/Hello.java"), "class Hello {}\n");
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/files/search").param("q", "hello"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.entries[0].path").value("src/Hello.java"))
        .andExpect(jsonPath("$.entries[0].dir").value(false));
  }

  @Test
  void fileReturnsText(@TempDir Path tmp) throws Exception {
    Files.writeString(tmp.resolve("A.java"), "class A {}\n");
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/file").param("path", "A.java"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.text").value("class A {}\n"))
        .andExpect(jsonPath("$.truncated").value(false));
  }

  @Test
  void fileEscapeIsChinese4xx(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    assertChinese4xx(    mvc.perform(get("/api/file").param("path", "../secret")).andReturn());
  }

  @Test
  void postFileCreates(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    mvc.perform(
            post("/api/file")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"op\":\"create\",\"path\":\"n.txt\"}"))
        .andExpect(status().isOk());
    assertTrue(Files.exists(tmp.resolve("n.txt")));
  }

  @Test
  void changesNonGitIsEmptyWithChinese(@TempDir Path tmp) throws Exception {
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    MvcResult result = mvc.perform(get("/api/changes").param("taskId", "t1")).andExpect(status().isOk()).andReturn();
    JsonNode json = mapper.readTree(result.getResponse().getContentAsString());
    assertTrue(json.get("files").isEmpty());
    assertTrue(json.get("message").asText().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void openDelegatesToCursorOpener() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    mvc.perform(
            post("/api/open")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"taskId\":\"t1\",\"path\":\"A.java\",\"line\":3}"))
        .andExpect(status().isOk());
    verify(opener).open(any(), eq("A.java"), eq(3));
  }

  @Test
  void ymlBindsLocalhostOnly() throws Exception {
    String yml = Files.readString(Path.of("src/main/resources/application.yml"));
    assertTrue(yml.contains("address: 127.0.0.1"));
    assertFalse(yml.contains("0.0.0.0"));
  }

  @Test
  void daemonSourcesDoNotReadSessionFiles() throws Exception {
    Path dir = Path.of("src/main/java/com/loopaide/daemon");
    try (var walk = Files.walk(dir)) {
      walk.filter(p -> p.toString().endsWith(".java"))
          .forEach(
              p -> {
                try {
                  String src = Files.readString(p);
                  assertFalse(src.contains(".codex/sessions"), p.toString());
                  assertFalse(src.contains("store.db"), p.toString());
                  assertFalse(src.contains("agent-transcripts"), p.toString());
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
              });
    }
  }

  @Test
  void skillsWorksWithCwdWithoutLoop(@TempDir Path tmp) throws Exception {
    Path skillDir = tmp.resolve(".cursor/skills/loopaide-api-ping");
    Files.createDirectories(skillDir);
    Files.writeString(
        skillDir.resolve("SKILL.md"),
        """
        ---
        name: loopaide-api-ping
        description: api catalog ping
        ---
        SECRET_SKILL_BODY_XYZ
        """);

    mvc.perform(get("/api/skills").param("cwd", tmp.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-api-ping')].description").value("api catalog ping"));
  }

  @Test
  void skillsReturnsMetadataForCurrentLoopWorkspace(@TempDir Path tmp) throws Exception {
    Path skillDir = tmp.resolve(".cursor/skills/loopaide-api-ping");
    Files.createDirectories(skillDir);
    Files.writeString(
        skillDir.resolve("SKILL.md"),
        """
        ---
        name: loopaide-api-ping
        description: api catalog ping
        ---
        SECRET_SKILL_BODY_XYZ
        """);
    Loop loop = sampleLoop();
    loop.setWorkspace(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    MvcResult result =
        mvc.perform(get("/api/skills"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.skills").isArray())
            .andExpect(jsonPath("$.skills[?(@.name=='loopaide-api-ping')].description").value("api catalog ping"))
            .andExpect(jsonPath("$.skills[?(@.name=='loopaide-api-ping')].scope").value("workspace"))
            .andExpect(jsonPath("$.skills[?(@.name=='loopaide-api-ping')].conflict").value(false))
            .andExpect(jsonPath("$.skills[?(@.name=='loopaide')].scope").value("system"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertFalse(body.contains("SECRET_SKILL_BODY_XYZ"));
    assertFalse(body.contains("\"body\""));
    assertFalse(body.contains("\"content\""));
  }

  @Test
  void skillsUsesTaskAssigneeAndCwd(@TempDir Path tmp) throws Exception {
    Path mainWs = tmp.resolve("main");
    Path taskWs = tmp.resolve("task");
    Files.createDirectories(mainWs.resolve(".claude/skills/main-only"));
    Files.writeString(
        mainWs.resolve(".claude/skills/main-only/SKILL.md"),
        "---\nname: loopaide-main-only\ndescription: main\n---\nMAIN_BODY\n");
    Files.createDirectories(taskWs.resolve(".codex/skills/task-only"));
    Files.writeString(
        taskWs.resolve(".codex/skills/task-only/SKILL.md"),
        "---\nname: loopaide-task-only\ndescription: task\n---\nTASK_BODY\n");
    Loop loop = sampleLoop();
    loop.setWorkspace(mainWs.toString());
    loop.getTasks().getFirst().setCwd(taskWs.toString());
    loop.getTasks().getFirst().setAssignee("codex");
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));

    mvc.perform(get("/api/skills"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-main-only')]").isNotEmpty())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-task-only')]").isEmpty());
    mvc.perform(get("/api/skills").param("taskId", "t1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-task-only')]").isNotEmpty())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-main-only')]").isEmpty());
  }

  @Test
  void chatExpandsSkillsAndPersistsOriginal(@TempDir Path tmp) throws Exception {
    Path skillDir = tmp.resolve(".cursor/skills/loopaide-api-ping");
    Files.createDirectories(skillDir);
    Files.writeString(
        skillDir.resolve("SKILL.md"),
        """
        ---
        name: loopaide-api-ping
        description: api catalog ping
        ---
        ping body
        """);
    Loop loop = sampleLoop();
    loop.setWorkspace(tmp.toString());
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.chat(eq("a1"), any(), nullable(String.class), nullable(String.class))).thenReturn("好");

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"/loopaide-api-ping 帮我写\"}"))
        .andExpect(status().isOk());

    verify(store, atLeastOnce())
        .appendChat(eq("a1"), argThat(line -> line.contains("/loopaide-api-ping") && line.contains("帮我写")));
    verify(loops)
        .chat(
            eq("a1"),
            argThat(
                text ->
                    text.contains("# Selected skill: loopaide-api-ping")
                        && text.contains("帮我写")
                        && !text.replaceFirst("(?s).*</skill>", "").contains("/loopaide-api-ping")),
            nullable(String.class),
            nullable(String.class));
  }

  @Test
  void continueTaskExpandsSkills(@TempDir Path tmp) throws Exception {
    Path skillDir = tmp.resolve(".agents/skills/loopaide-api-ping");
    Files.createDirectories(skillDir);
    Files.writeString(
        skillDir.resolve("SKILL.md"),
        """
        ---
        name: loopaide-api-ping
        description: api catalog ping
        ---
        ping body
        """);
    Loop loop = sampleLoop();
    loop.getTasks().getFirst().setCwd(tmp.toString());
    loop.getTasks().getFirst().setAssignee("codex");
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.continueTask(eq("a1"), eq("t1"), any(), nullable(String.class), nullable(String.class))).thenReturn(loop);

    mvc.perform(
            post("/api/continue")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"taskId\":\"t1\",\"prompt\":\"/loopaide-api-ping 继续\"}"))
        .andExpect(status().isOk());

    verify(loops)
        .continueTask(
            eq("a1"),
            eq("t1"),
            argThat(
                text ->
                    text.contains("# Selected skill: loopaide-api-ping")
                        && text.contains("继续")
                        && !text.replaceFirst("(?s).*</skill>", "").contains("/loopaide-api-ping")),
            nullable(String.class),
            nullable(String.class));
  }

  @Test
  void chatForwardsCliModeAndModel() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.chat(any(), any(), any(), any())).thenReturn("ok");

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"hi\",\"mode\":\"ask\",\"model\":\"cursor-grok-4.6-low\"}"))
        .andExpect(status().isOk());

    verify(loops).chat(eq("a1"), eq("hi"), eq("ask"), eq("cursor-grok-4.6-low"));
  }

  @Test
  void stopMainDoesNotRequireTaskId() throws Exception {
    Loop loop = sampleLoop();
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.stopMain("a1")).thenReturn(loop);

    mvc.perform(
            post("/api/stop")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"target\":\"main\"}"))
        .andExpect(status().isOk());

    verify(loops).stopMain("a1");
  }

  private MvcResult postJson(String path, String json) throws Exception {
    return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
  }

  private void assertChinese4xx(MvcResult result) throws Exception {
    int status = result.getResponse().getStatus();
    assertTrue(status >= 400 && status < 500, "status=" + status);
    JsonNode json = mapper.readTree(result.getResponse().getContentAsString());
    assertTrue(json.has("error"));
    assertTrue(json.get("error").asText().matches(".*[\\u4e00-\\u9fff].*"));
  }

  private static Loop sampleLoop() {
    Loop loop = new Loop();
    loop.setId("a1");
    loop.setGoal("补测试");
    loop.setMainAgent("cursor");
    loop.setMainKind("cli-cursor");
    loop.setMainControl("harness");
    loop.setMainWorkerId("cursor:abc");
    Task t = new Task();
    t.setId("t1");
    t.setTitle("补登录测试");
    t.setControl("harness");
    t.setAssignee("codex");
    loop.getTasks().add(t);
    return loop;
  }

  private static void git(Path cwd, String... args) throws Exception {
    String[] cmd = new String[args.length + 1];
    cmd[0] = "git";
    System.arraycopy(args, 0, cmd, 1, args.length);
    Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
    p.getInputStream().readAllBytes();
    if (p.waitFor() != 0) {
      throw new IllegalStateException("git failed");
    }
  }
}
