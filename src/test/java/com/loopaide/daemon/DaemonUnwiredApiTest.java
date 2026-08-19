package com.loopaide.daemon;

import com.loopaide.session.SessionStore;
import com.loopaide.store.Store;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.SubAgentRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ApiController.class)
class DaemonUnwiredApiTest {
  @Autowired MockMvc mvc;
  @MockBean Store store;
  @MockBean SessionStore sessions;
  @MockBean SubAgentRegistry subs;
  @MockBean MainAgentRegistry mains;
  @MockBean PtyHub ptyHub;
  @MockBean CursorOpener opener;

  @BeforeEach
  void stubs() {
    when(store.listLoops()).thenReturn(List.of());
    when(store.currentId()).thenReturn(Optional.empty());
    when(subs.all()).thenReturn(List.of());
    when(mains.all()).thenReturn(List.of());
    when(ptyHub.isLive(any())).thenReturn(false);
  }

  @Test
  void planWithoutLoopServiceIs503Chinese() throws Exception {
    mvc.perform(
            post("/api/plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"goal\":\"补测试\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("编排服务尚未接线"));
  }
}
