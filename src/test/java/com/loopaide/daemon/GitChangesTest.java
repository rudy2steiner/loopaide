package com.loopaide.daemon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitChangesTest {
  @Test
  void nonGitRepo(@TempDir Path tmp) {
    Map<String, Object> out = GitChanges.inspect(tmp);
    assertTrue(((java.util.List<?>) out.get("files")).isEmpty());
    assertTrue(out.get("message").toString().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void listsDirtyFile(@TempDir Path tmp) throws Exception {
    git(tmp, "init", "--initial-branch=main");
    git(tmp, "config", "user.email", "t@t.t");
    git(tmp, "config", "user.name", "t");
    Files.writeString(tmp.resolve("A.java"), "one\n");
    git(tmp, "add", "A.java");
    git(tmp, "commit", "-m", "init");
    Files.writeString(tmp.resolve("A.java"), "two\n");

    Map<String, Object> out = GitChanges.inspect(tmp);
    @SuppressWarnings("unchecked")
    java.util.List<Map<String, String>> files = (java.util.List<Map<String, String>>) out.get("files");
    assertEquals(1, files.size());
    assertTrue(files.getFirst().get("path").contains("A.java"));
    assertEquals(" M", files.getFirst().get("status"));
    assertTrue(out.get("diff").toString().contains("two"));
  }

  @Test
  void fileReturnsHeadAndWorktree(@TempDir Path tmp) throws Exception {
    git(tmp, "init", "--initial-branch=main");
    git(tmp, "config", "user.email", "t@t.t");
    git(tmp, "config", "user.name", "t");
    Files.writeString(tmp.resolve("A.java"), "one\n");
    git(tmp, "add", "A.java");
    git(tmp, "commit", "-m", "init");
    Files.writeString(tmp.resolve("A.java"), "two\n");

    Map<String, Object> out = GitChanges.file(tmp, "A.java");
    assertEquals("A.java", out.get("path"));
    assertEquals("one\n", out.get("original"));
    assertEquals("two\n", out.get("modified"));
  }

  @Test
  void fileUntrackedOriginalIsEmpty(@TempDir Path tmp) throws Exception {
    git(tmp, "init", "--initial-branch=main");
    git(tmp, "config", "user.email", "t@t.t");
    git(tmp, "config", "user.name", "t");
    Files.writeString(tmp.resolve("README"), "x\n");
    git(tmp, "add", "README");
    git(tmp, "commit", "-m", "init");
    Files.writeString(tmp.resolve("New.java"), "class N {}\n");

    Map<String, Object> out = GitChanges.file(tmp, "New.java");
    assertEquals("", out.get("original"));
    assertEquals("class N {}\n", out.get("modified"));
  }

  @Test
  void fileRejectsEscape(@TempDir Path tmp) {
    org.junit.jupiter.api.Assertions.assertThrows(
        ApiException.class, () -> GitChanges.file(tmp, "../secret"));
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
