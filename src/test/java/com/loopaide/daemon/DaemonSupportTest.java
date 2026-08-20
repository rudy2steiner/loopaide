package com.loopaide.daemon;

import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.store.FileStore;
import com.loopaide.store.Store;
import com.loopaide.workers.SubAgentRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.store.Loop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DaemonSupportTest {
  @Test
  void pidFileRoundTrip(@TempDir Path tmp) throws Exception {
    Store store = new FileStore(tmp);
    PtyHub hub = new PtyHub(store, new SubAgentRegistry(), new ObjectMapper());
    PidFileLifecycle life = new PidFileLifecycle(store, hub);
    life.run(null);
    Path pid = tmp.resolve("loopaide.pid");
    assertTrue(Files.exists(pid));
    assertEquals(String.valueOf(ProcessHandle.current().pid()), Files.readString(pid).trim());
    life.destroy();
    assertFalse(Files.exists(pid));
  }

  @Test
  void cursorCommandOpensCwdOrFile() {
    Path cwd = Path.of("/tmp/work").toAbsolutePath().normalize();
    assertEquals(List.of("/bin/cursor", cwd.toString()), CursorOpener.command("/bin/cursor", cwd, null, null));
    List<String> file = CursorOpener.command("/bin/cursor", cwd, "src/A.java", 12);
    assertEquals("/bin/cursor", file.get(0));
    assertEquals("-g", file.get(1));
    assertTrue(file.get(2).endsWith("src/A.java:12"));
    assertEquals(3, file.size());
  }

  @Test
  void cursorRejectsPathEscape() {
    Path cwd = Path.of("/tmp/work").toAbsolutePath().normalize();
    ApiException ex =
        assertThrows(ApiException.class, () -> CursorOpener.command("/bin/cursor", cwd, "../secret", null));
    assertEquals(400, ex.status());
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void missingCursorIsChinese() {
    CursorOpener opener =
        new CursorOpener() {
          @Override
          protected String findBinary(String name) {
            return null;
          }
        };
    ApiException ex = assertThrows(ApiException.class, () -> opener.open(Path.of("/tmp"), null, null));
    assertTrue(ex.getMessage().contains("cursor") || ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void localhostCustomizer() {
    var factory = mock(org.springframework.boot.web.servlet.server.ConfigurableServletWebServerFactory.class);
    new DaemonConfig().localhostOnly().customize(factory);
    org.mockito.Mockito.verify(factory).setAddress(org.mockito.ArgumentMatchers.argThat(a -> a.getHostAddress().equals("127.0.0.1")));
  }

  @Test
  void resolveShellUsesWorkspaceWithoutMainSession(@TempDir Path tmp) {
    Store store = mock(Store.class);
    Loop loop = new Loop();
    loop.setId("loop-1");
    loop.setWorkspace(tmp.toString());
    when(store.currentId()).thenReturn(java.util.Optional.of("loop-1"));
    when(store.get("loop-1")).thenReturn(java.util.Optional.of(loop));
    PtyHub hub = new PtyHub(store, new SubAgentRegistry(), new ObjectMapper());
    PtyHub.AttachTarget at = hub.resolve(null, "shell", null, "2");
    assertEquals("loop-1", at.loopId());
    assertEquals(null, at.taskId());
    assertEquals("shell:loop-1:2", at.workerId());
    assertEquals(tmp.toAbsolutePath().normalize(), at.cwd());
  }

  @Test
  void resolveShellUsesChatSessionWithoutLoop(@TempDir Path tmp) {
    Store store = mock(Store.class);
    String workerId = "cursor:c1728737-288c-4dd7-99c7-922b7e13eed7";
    when(store.get(workerId)).thenReturn(java.util.Optional.empty());
    when(store.currentId()).thenReturn(java.util.Optional.empty());
    SessionStore sessions = mock(SessionStore.class);
    when(sessions.findRecord(workerId))
        .thenReturn(
            java.util.Optional.of(
                new SessionRecord(workerId, "cursor", tmp.toString(), "t0", "t1", null, "对话")));
    PtyHub hub = new PtyHub(store, new SubAgentRegistry(), new ObjectMapper());
    hub.setSessionStore(sessions);
    PtyHub.AttachTarget at = hub.resolve(workerId, "shell", null, "1");
    assertEquals(workerId, at.loopId());
    assertEquals("shell:" + workerId + ":1", at.workerId());
    assertEquals(tmp.toAbsolutePath().normalize(), at.cwd());
  }

  @Test
  void resolveShellUsesExplicitCwdWhenNoLoopOrSession(@TempDir Path tmp) {
    Store store = mock(Store.class);
    when(store.get("cursor:missing")).thenReturn(java.util.Optional.empty());
    when(store.currentId()).thenReturn(java.util.Optional.empty());
    PtyHub hub = new PtyHub(store, new SubAgentRegistry(), new ObjectMapper());
    PtyHub.AttachTarget at = hub.resolve("cursor:missing", "shell", null, "1", null, tmp.toString());
    assertEquals("shell:cursor:missing:1", at.workerId());
    assertEquals(tmp.toAbsolutePath().normalize(), at.cwd());
  }

  @Test
  void websocketCloseKillsShellPty(@TempDir Path tmp) throws Exception {
    PtyHub hub = new PtyHub(mock(Store.class), new SubAgentRegistry(), new ObjectMapper());
    PtyHub.LivePty live = hub.start("shell:loop-1:1", List.of("/bin/sleep", "30"), tmp);
    try {
      assertTrue(live.process.isAlive());
      WebSocketSession session = mock(WebSocketSession.class);
      Map<String, Object> attrs = new HashMap<>();
      attrs.put("workerId", "shell:loop-1:1");
      when(session.getAttributes()).thenReturn(attrs);
      live.viewers.add(session);
      hub.afterConnectionClosed(session, CloseStatus.NORMAL);
      assertTrue(live.process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS));
      assertFalse(live.process.isAlive());
    } finally {
      hub.close();
    }
  }

  @Test
  void resolveMainWithoutSessionFails() {
    Store store = mock(Store.class);
    Loop loop = new Loop();
    loop.setId("a");
    when(store.currentId()).thenReturn(java.util.Optional.of("a"));
    when(store.get("a")).thenReturn(java.util.Optional.of(loop));
    PtyHub hub = new PtyHub(store, new SubAgentRegistry(), new ObjectMapper());
    ApiException ex = assertThrows(ApiException.class, () -> hub.resolve(null, "main", null));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void websocketCloseDoesNotKillPty() throws Exception {
    PtyHub hub = new PtyHub(mock(Store.class), new SubAgentRegistry(), new ObjectMapper());
    PtyHub.LivePty live = hub.start("w1", List.of("/bin/sleep", "30"), Path.of(System.getProperty("java.io.tmpdir")));
    try {
      assertTrue(live.process.isAlive());
      WebSocketSession session = mock(WebSocketSession.class);
      Map<String, Object> attrs = new HashMap<>();
      attrs.put("workerId", "w1");
      when(session.getAttributes()).thenReturn(attrs);
      live.viewers.add(session);
      hub.afterConnectionClosed(session, CloseStatus.NORMAL);
      assertTrue(live.process.isAlive());
      assertFalse(live.viewers.contains(session));
    } finally {
      hub.close();
      live.process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
    }
    assertFalse(live.process.isAlive());
  }
}
