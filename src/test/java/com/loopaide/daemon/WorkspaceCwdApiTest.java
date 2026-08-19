package com.loopaide.daemon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopaide.orchestrator.LoopService;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.store.Store;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.StreamReader;
import com.loopaide.workers.SubAgentRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ApiController.class)
class WorkspaceCwdApiTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @MockBean Store store;
  @MockBean SessionStore sessions;
  @MockBean SubAgentRegistry subs;
  @MockBean MainAgentRegistry mains;
  @MockBean PtyHub ptyHub;
  @MockBean CursorOpener opener;
  @MockBean LoopService loops;
  @MockBean StreamReader streamReader;

  @BeforeEach
  void stubs() {
    when(store.listLoops()).thenReturn(List.of());
    when(store.currentId()).thenReturn(Optional.empty());
    when(subs.all()).thenReturn(List.of());
    when(mains.all()).thenReturn(List.of());
  }

  @Test
  void filesDefaultToUserHomeWhenNoLoop(@TempDir Path tmp) throws Exception {
    Path home = tmp.resolve("home");
    Files.createDirectories(home);
    Files.writeString(home.resolve("note.txt"), "hello\n");
    String prior = System.getProperty("user.home");
    System.setProperty("user.home", home.toString());
    try {
      mvc.perform(get("/api/files"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.cwd").value(home.toAbsolutePath().normalize().toString()))
          .andExpect(jsonPath("$.entries[?(@.name=='note.txt')].dir").value(false));
    } finally {
      if (prior == null) {
        System.clearProperty("user.home");
      } else {
        System.setProperty("user.home", prior);
      }
    }
  }

  @Test
  void filesAcceptExplicitCwd(@TempDir Path tmp) throws Exception {
    Files.writeString(tmp.resolve("A.java"), "class A {}\n");

    mvc.perform(get("/api/files").param("cwd", tmp.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cwd").value(tmp.toAbsolutePath().normalize().toString()))
        .andExpect(jsonPath("$.entries[?(@.name=='A.java')].dir").value(false));
  }

  @Test
  void filesResolveCwdFromSessionId(@TempDir Path tmp) throws Exception {
    Files.writeString(tmp.resolve("B.java"), "class B {}\n");
    when(sessions.findRecord("cursor:native-1"))
        .thenReturn(
            Optional.of(
                new SessionRecord(
                    "cursor:native-1",
                    "cursor",
                    tmp.toString(),
                    "2026-08-19T00:00:00Z",
                    "2026-08-19T00:00:00Z",
                    null,
                    null)));

    mvc.perform(get("/api/files").param("sessionId", "cursor:native-1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.entries[?(@.name=='B.java')].dir").value(false));
  }

  @Test
  void filesResolveCwdFromWorkerId(@TempDir Path tmp) throws Exception {
    Files.writeString(tmp.resolve("C.java"), "class C {}\n");
    when(sessions.findRecord("codex:thread-9"))
        .thenReturn(
            Optional.of(
                new SessionRecord(
                    "codex:thread-9",
                    "codex",
                    tmp.toString(),
                    "2026-08-19T00:00:00Z",
                    "2026-08-19T00:00:00Z",
                    null,
                    null)));

    mvc.perform(get("/api/files").param("workerId", "codex:thread-9"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.entries[?(@.name=='C.java')].dir").value(false));
  }

  @Test
  void searchFilesAcceptCwd(@TempDir Path tmp) throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    Files.writeString(tmp.resolve("src/Hello.java"), "class Hello {}\n");

    mvc.perform(get("/api/files/search").param("cwd", tmp.toString()).param("q", "hello"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.entries[0].path").value("src/Hello.java"));
  }

  @Test
  void fileReadAcceptCwd(@TempDir Path tmp) throws Exception {
    Files.writeString(tmp.resolve("A.java"), "class A {}\n");

    mvc.perform(get("/api/file").param("cwd", tmp.toString()).param("path", "A.java"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.text").value("class A {}\n"));
  }

  @Test
  void postFileAcceptCwd(@TempDir Path tmp) throws Exception {
    mvc.perform(
            post("/api/file")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"op\":\"create\",\"path\":\"n.txt\",\"cwd\":\""
                        + tmp.toAbsolutePath().normalize()
                        + "\"}"))
        .andExpect(status().isOk());
    org.junit.jupiter.api.Assertions.assertTrue(Files.exists(tmp.resolve("n.txt")));
  }

  @Test
  void postFileWriteBase64Inbox(@TempDir Path tmp) throws Exception {
    String b64 = java.util.Base64.getEncoder().encodeToString(new byte[] {(byte) 0x89, 0x50, 0x4e, 0x47});
    mvc.perform(
            post("/api/file")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"op\":\"writeb64\",\"path\":\"inbox/shot.png\",\"text\":\""
                        + b64
                        + "\",\"cwd\":\""
                        + tmp.toAbsolutePath().normalize()
                        + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.path").value("inbox/shot.png"))
        .andExpect(jsonPath("$.abs").value(tmp.resolve("inbox/shot.png").toAbsolutePath().normalize().toString()));
    org.junit.jupiter.api.Assertions.assertTrue(Files.exists(tmp.resolve("inbox/shot.png")));
  }

  @Test
  void changesAcceptCwd(@TempDir Path tmp) throws Exception {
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
  void skillsAcceptSessionKind(@TempDir Path tmp) throws Exception {
    Path skillDir = tmp.resolve(".codex/skills/task-only");
    Files.createDirectories(skillDir);
    Files.writeString(
        skillDir.resolve("SKILL.md"),
        "---\nname: loopaide-task-only\ndescription: task\n---\nTASK_BODY\n");
    when(sessions.findRecord("codex:thread-9"))
        .thenReturn(
            Optional.of(
                new SessionRecord(
                    "codex:thread-9",
                    "codex",
                    tmp.toString(),
                    "2026-08-19T00:00:00Z",
                    "2026-08-19T00:00:00Z",
                    null,
                    null)));

    mvc.perform(get("/api/skills").param("sessionId", "codex:thread-9"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skills[?(@.name=='loopaide-task-only')]").isNotEmpty());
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
