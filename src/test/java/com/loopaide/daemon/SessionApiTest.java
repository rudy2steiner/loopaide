package com.loopaide.daemon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.orchestrator.LoopService;
import com.loopaide.session.SessionChatRunner;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.store.Store;
import com.loopaide.workers.CursorSubAgent;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.StreamReader;
import com.loopaide.workers.SubAgent;
import com.loopaide.workers.SubAgentRegistry;
import com.loopaide.workers.WorkerTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SessionApiTest {
  @TempDir Path tmp;

  private MockMvc mvc;
  private SessionStore sessions;
  private Store store;
  private LoopService loops;
  private SubAgent cursor;
  private final ObjectMapper mapper = new ObjectMapper();
  private final List<WorkerTypes.SpawnRequest> spawns = new CopyOnWriteArrayList<>();
  private final List<WorkerTypes.ResumeRequest> resumes = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setup() {
    sessions = new SessionStore(tmp);
    cursor = mockCursor();
    SubAgentRegistry registry = new SubAgentRegistry();
    registry.register(cursor);
    SessionChatRunner runner = new SessionChatRunner(sessions, registry);
    store = mock(Store.class);
    loops = mock(LoopService.class);
    MainAgentRegistry mains = mock(MainAgentRegistry.class);
    PtyHub ptyHub = mock(PtyHub.class);
    CursorOpener opener = mock(CursorOpener.class);
    StreamReader streamReader = mock(StreamReader.class);
    when(store.listLoops()).thenReturn(List.of());
    when(store.currentId()).thenReturn(Optional.empty());
    when(mains.all()).thenReturn(List.of());
    when(ptyHub.isLive(any())).thenReturn(false);
    ApiController api =
        new ApiController(store, sessions, registry, mains, ptyHub, opener, mapper);
    api.setLoopService(loops);
    api.setStreamReader(streamReader);
    api.setSessionChatRunner(runner);
    SessionApiController sessionApi = new SessionApiController(sessions, registry, runner);
    mvc =
        MockMvcBuilders.standaloneSetup(api, sessionApi)
            .setControllerAdvice(new ApiExceptionHandler())
            .build();
  }

  @Test
  void createCursorSessionThenChatWritesUserLineWithoutLoop() throws Exception {
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              Path pending;
              try (var stream = Files.list(tmp.resolve("sessions"))) {
                pending =
                    stream
                        .filter(
                            p ->
                                p.getFileName().toString().startsWith("_pending-")
                                    && p.getFileName().toString().endsWith(".jsonl"))
                        .findFirst()
                        .orElseThrow();
              }
              String body = Files.readString(pending, StandardCharsets.UTF_8);
              assertTrue(body.contains("先不要动手改代码"));
              return catSpec(initAndResult("native-api", "收到"));
            });

    String created =
        mvc.perform(
                post("/api/sessions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"cursor\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.kind").value("cursor"))
            .andExpect(jsonPath("$.cwd").value(""))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode rec = mapper.readTree(created);
    String workerId = rec.path("workerId").asText();
    assertFalse(workerId.isBlank());

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"先不要动手改代码\",\"workerId\":\"" + workerId + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:native-api"))
        .andExpect(jsonPath("$.assistantText").value("收到"));

    verify(loops, never()).planAndReply(any(), any(Boolean.class), any());
    verify(loops, never()).chat(any(), any(), any(), any());
    assertEquals(1, spawns.size());
    assertTrue(sessions.get("cursor:native-api").events().getFirst().get("text").equals("先不要动手改代码"));
  }

  @Test
  void unknownKindFailsInChineseWithRegisteredKinds() throws Exception {
    String body =
        mvc.perform(
                post("/api/sessions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"claude\"}"))
            .andExpect(status().isBadRequest())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode json = mapper.readTree(body);
    assertTrue(json.path("error").asText().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(json.path("error").asText().contains("未知"));
    assertTrue(json.path("error").asText().contains("cursor"));
  }

  @Test
  void logsByWorkerIdAndSessionIdReturnFullEventsMissingFileEmpty() throws Exception {
    SessionRecord pending = sessions.create("cursor", tmp.toString());
    String localId = pending.pending();
    sessions.appendUser(localId, "hello");
    SessionRecord bound = sessions.bind(localId, "sess-logs");
    sessions.appendAssistant(bound.workerId(), "hi");

    mvc.perform(get("/api/logs").param("workerId", "cursor:sess-logs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.events.length()").value(2))
        .andExpect(jsonPath("$.events[0].role").value("user"))
        .andExpect(jsonPath("$.events[0].text").value("hello"))
        .andExpect(jsonPath("$.events[1].role").value("assistant"))
        .andExpect(jsonPath("$.events[1].text").value("hi"));

    mvc.perform(get("/api/logs").param("sessionId", "sess-logs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.events.length()").value(2))
        .andExpect(jsonPath("$.events[1].text").value("hi"));

    mvc.perform(get("/api/logs").param("sessionId", localId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:sess-logs"))
        .andExpect(jsonPath("$.events.length()").value(2))
        .andExpect(jsonPath("$.events[0].text").value("hello"));

    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions[0].workerId").value("cursor:sess-logs"))
        .andExpect(jsonPath("$.sessions[0].pending").value(localId))
        .andExpect(jsonPath("$.sessions[0].cwd").value(tmp.toString()));

    mvc.perform(get("/api/logs").param("sessionId", "missing-session"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.events").isEmpty());
  }

  @Test
  void listKeepsSkippedAskWaitingUntilUserMessage() throws Exception {
    SessionRecord pending = sessions.create("cursor", tmp.toString(), "可视化");
    SessionRecord bound = sessions.bind(pending.pending(), "sess-wait");
    sessions.appendAsk(
        bound.workerId(),
        "c-ask",
        "范围？",
        List.of(java.util.Map.of("id", "q1", "prompt", "范围？")));
    sessions.appendAskSkip(bound.workerId(), "c-ask");

    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions.length()").value(1))
        .andExpect(jsonPath("$.sessions[0].workerId").value("cursor:sess-wait"))
        .andExpect(jsonPath("$.sessions[0].activity").value(org.hamcrest.Matchers.startsWith("等待用户回答")))
        .andExpect(jsonPath("$.currentLoopId").doesNotExist());

    sessions.appendUser(bound.workerId(), "任务 DAG");
    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions[0].activity").value(""));
  }

  @Test
  void stopThenChatResumesSameSessionId() throws Exception {
    when(cursor.spawn(any()))
        .thenAnswer(
            inv -> {
              spawns.add(inv.getArgument(0));
              return catSpec(initAndResult("native-resume", "第一轮"));
            });
    when(cursor.resume(any()))
        .thenAnswer(
            inv -> {
              resumes.add(inv.getArgument(0));
              return catSpec(initAndResult("native-resume", "第二轮"));
            });

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"hello\",\"kind\":\"cursor\",\"cwd\":\"" + tmp + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:native-resume"));

    mvc.perform(
            post("/api/stop")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"cursor:native-resume\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:native-resume"))
        .andExpect(jsonPath("$.stopped").value(true));

    mvc.perform(
            post("/api/sessions/stop")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"cursor:native-resume\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:native-resume"));

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"again\",\"workerId\":\"cursor:native-resume\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:native-resume"))
        .andExpect(jsonPath("$.assistantText").value("第二轮"));

    assertEquals(1, spawns.size());
    assertEquals(1, resumes.size());
    assertEquals("native-resume", resumes.getFirst().nativeSessionId());
    verify(loops, never()).planAndReply(any(), any(Boolean.class), any());
  }

  @Test
  void sessionChatStreamDoesNotRepeatPreToolTextAtEnd() throws Exception {
    String preTool = "I'll read all three files in parallel.";
    when(cursor.spawn(any()))
        .thenReturn(
            catSpec(
                "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"native-sse-order\"}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\""
                    + preTool
                    + "\"}}}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"call-read\",\"name\":\"Read\",\"input\":{\"file_path\":\"README.md\"}}}}\n"
                    + "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"call-read\",\"content\":\"file body\"}]}}\n"
                    + "{\"type\":\"stream_event\",\"event\":{\"type\":\"content_block_delta\",\"index\":2,\"delta\":{\"type\":\"text_delta\",\"text\":\"Done reading.\"}}}\n"
                    + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\""
                    + preTool
                    + "\\nDone reading.\"}\n"));

    MvcResult started =
        mvc.perform(
                post("/api/chat/stream")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .content("{\"message\":\"inspect\",\"kind\":\"cursor\",\"cwd\":\"" + tmp + "\"}"))
            .andExpect(request().asyncStarted())
            .andReturn();
    String body =
        new String(
            mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray(),
            StandardCharsets.UTF_8);

    assertTrue(body.contains("event:tool"));
    assertTrue(body.lastIndexOf(preTool) < body.indexOf("event:tool"), body);
  }

  @Test
  void renameAndDeleteSessionByWorkerId() throws Exception {
    SessionRecord pending = sessions.create("cursor", tmp.toString(), "旧名");
    SessionRecord bound = sessions.bind(pending.pending(), "sess-manage");
    sessions.appendUser(bound.workerId(), "hello");

    mvc.perform(
            post("/api/sessions/rename")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"cursor:sess-manage\",\"title\":\"新对话标题\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value("cursor:sess-manage"))
        .andExpect(jsonPath("$.title").value("新对话标题"));

    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions[0].title").value("新对话标题"));

    mvc.perform(
            post("/api/sessions/delete")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"cursor:sess-manage\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.deleted").value(true))
        .andExpect(jsonPath("$.workerId").value("cursor:sess-manage"));

    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions.length()").value(0));
    assertTrue(Files.notExists(tmp.resolve("sessions").resolve("sess-manage.jsonl")));
  }

  @Test
  void createLeavesCwdEmptyUntilBound() throws Exception {
    String created =
        mvc.perform(
                post("/api/sessions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"cursor\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.cwd").value(""))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String workerId = mapper.readTree(created).path("workerId").asText();
    assertFalse(workerId.isBlank());

    Path ws = tmp.resolve("proj");
    Files.createDirectories(ws);
    mvc.perform(
            post("/api/sessions/cwd")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"" + workerId + "\",\"cwd\":\"" + ws + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workerId").value(workerId))
        .andExpect(jsonPath("$.cwd").value(ws.toAbsolutePath().normalize().toString()));

    mvc.perform(get("/api/sessions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions[0].cwd").value(ws.toAbsolutePath().normalize().toString()));
  }

  @Test
  void chatWithLoopIdStillGoesToLoopService() throws Exception {
    com.loopaide.store.Loop loop = new com.loopaide.store.Loop();
    loop.setId("a1");
    loop.setMainAgent("cursor");
    loop.setMainKind("cli-cursor");
    loop.setMainControl("harness");
    when(store.currentId()).thenReturn(Optional.of("a1"));
    when(store.get("a1")).thenReturn(Optional.of(loop));
    when(loops.chat(eq("a1"), any(), nullable(String.class), nullable(String.class)))
        .thenReturn("loop-reply");
    when(loops.chat("a1", "hi")).thenReturn("loop-reply");

    mvc.perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"hi\",\"loopId\":\"a1\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assistantText").value("loop-reply"));

    verify(loops).chat(eq("a1"), eq("hi"), nullable(String.class), nullable(String.class));
    assertTrue(spawns.isEmpty());
    assertTrue(resumes.isEmpty());
  }

  private WorkerTypes.SpawnSpec catSpec(String body) throws Exception {
    Path out = Files.createTempFile(tmp, "cli", ".txt");
    Files.writeString(out, body, StandardCharsets.UTF_8);
    return new WorkerTypes.SpawnSpec(List.of("cat", out.toString()), tmp);
  }

  private static String initAndResult(String sessionId, String result) {
    return "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\""
        + sessionId
        + "\"}\n"
        + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\""
        + result
        + "\"}\n";
  }

  private static SubAgent mockCursor() {
    SubAgent cursor = mock(SubAgent.class);
    CursorSubAgent real = new CursorSubAgent("/none");
    when(cursor.kind()).thenReturn("cursor");
    when(cursor.discover())
        .thenReturn(Optional.of(new WorkerTypes.Discovered("cursor", Path.of("/bin/true"))));
    when(cursor.selectableAsSub()).thenReturn(true);
    when(cursor.parseLine(any())).thenAnswer(inv -> real.parseLine(inv.getArgument(0)));
    when(cursor.formatWorkerId(any())).thenAnswer(inv -> "cursor:" + inv.getArgument(0));
    when(cursor.parseNativeId(any())).thenAnswer(inv -> real.parseNativeId(inv.getArgument(0)));
    return cursor;
  }
}
