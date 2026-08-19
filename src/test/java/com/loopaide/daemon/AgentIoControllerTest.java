package com.loopaide.daemon;

import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import com.loopaide.workers.AgentIoArchive;
import com.loopaide.workers.AgentIoLog;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentIoController.class)
class AgentIoControllerTest {
  @Autowired MockMvc mvc;
  @MockBean Store store;

  @Test
  void missingCurrentLoopIs400Chinese() throws Exception {
    when(store.currentId()).thenReturn(Optional.empty());

    mvc.perform(get("/api/agent-io"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("没有活动 loop"));
  }

  @Test
  void unknownLoopIs404Chinese() throws Exception {
    when(store.get("missing")).thenReturn(Optional.empty());

    mvc.perform(get("/api/agent-io").param("loopId", "missing"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("找不到 loop"));
  }

  @Test
  void returnsParsedEventsForCurrentLoop() throws Exception {
    Loop loop = sampleLoop();
    String input =
        AgentIoLog.input(
            "req-1",
            loop.getId(),
            "main",
            "cursor",
            "plan",
            "native-7",
            "cursor:native-7",
            Path.of("/tmp/repo"),
            "expanded skill prompt");
    String output =
        AgentIoLog.output(
            "req-1",
            loop.getId(),
            "main",
            "cursor",
            "plan",
            "native-7",
            "cursor:native-7",
            Path.of("/tmp/repo"),
            99L,
            0,
            "success",
            12L,
            "ok");
    when(store.currentId()).thenReturn(Optional.of(loop.getId()));
    when(store.get(loop.getId())).thenReturn(Optional.of(loop));
    when(store.readLog(loop.getId(), AgentIoArchive.KEY)).thenReturn(List.of(input, output));

    mvc.perform(get("/api/agent-io"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.loopId").value("a1"))
        .andExpect(jsonPath("$.taskId").value(nullValue()))
        .andExpect(jsonPath("$.events.length()").value(2))
        .andExpect(jsonPath("$.events[0].event").value("agent.input"))
        .andExpect(jsonPath("$.events[0].requestId").value("req-1"))
        .andExpect(jsonPath("$.events[0].input").value("expanded skill prompt"))
        .andExpect(jsonPath("$.events[1].event").value("agent.output"))
        .andExpect(jsonPath("$.events[1].status").value("success"));
  }

  @Test
  void filtersEventsByTaskId() throws Exception {
    Loop loop = sampleLoop();
    String main =
        AgentIoLog.input(
            "req-main", loop.getId(), "main", "cursor", "chat", "s", "cursor:s", Path.of("/tmp"), "main prompt");
    String task =
        AgentIoLog.input(
            "req-t1", loop.getId(), "t1", "codex", "agent", "t", "codex:t", Path.of("/tmp"), "task prompt");
    when(store.get(loop.getId())).thenReturn(Optional.of(loop));
    when(store.readLog(loop.getId(), AgentIoArchive.KEY)).thenReturn(List.of(main, task));

    mvc.perform(get("/api/agent-io").param("loopId", loop.getId()).param("taskId", "t1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.loopId").value("a1"))
        .andExpect(jsonPath("$.taskId").value("t1"))
        .andExpect(jsonPath("$.events.length()").value(1))
        .andExpect(jsonPath("$.events[0].taskId").value("t1"))
        .andExpect(jsonPath("$.events[0].input").value("task prompt"));
  }

  private static Loop sampleLoop() {
    Loop loop = new Loop();
    loop.setId("a1");
    loop.setGoal("补测试");
    return loop;
  }
}
