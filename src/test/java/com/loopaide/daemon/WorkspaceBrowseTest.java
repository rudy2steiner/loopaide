package com.loopaide.daemon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceBrowseTest {
  @TempDir Path tmp;

  @Test
  void listsOneLevelWithDirsFirst() throws Exception {
    Files.createDirectories(tmp.resolve("src/nested"));
    Files.writeString(tmp.resolve("README.md"), "hi\n");
    Files.createDirectories(tmp.resolve("node_modules/pkg"));
    Files.writeString(tmp.resolve("node_modules/pkg/x.js"), "x");
    Files.createDirectories(tmp.resolve(".git"));

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> entries = (List<Map<String, Object>>) WorkspaceBrowse.list(tmp, "").get("entries");
    List<String> names = entries.stream().map(row -> String.valueOf(row.get("name"))).toList();
    assertEquals(List.of("src", "README.md"), names);
    assertEquals(true, entries.getFirst().get("dir"));
    assertEquals(false, entries.get(1).get("dir"));
    assertEquals("src", entries.getFirst().get("path"));
  }

  @Test
  void searchFindsJavaByNameAndSkipsIgnoredDirs() throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    Files.writeString(tmp.resolve("src/App.java"), "class App {}\n");
    Files.writeString(tmp.resolve("README.md"), "hi\n");
    Files.createDirectories(tmp.resolve("node_modules/pkg"));
    Files.writeString(tmp.resolve("node_modules/pkg/App.java"), "ignored\n");

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> entries =
        (List<Map<String, Object>>) WorkspaceBrowse.search(tmp, "app.java").get("entries");
    assertEquals(1, entries.size());
    assertEquals("src/App.java", entries.getFirst().get("path"));
  }

  @Test
  void searchRequiresQuery() {
    ApiException err = assertThrows(ApiException.class, () -> WorkspaceBrowse.search(tmp, "  "));
    assertEquals(400, err.status());
    assertTrue(err.getMessage().contains("搜索"));
  }

  @Test
  void listsNestedDir() throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    Files.writeString(tmp.resolve("src/A.java"), "class A {}\n");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> entries = (List<Map<String, Object>>) WorkspaceBrowse.list(tmp, "src").get("entries");
    assertEquals("A.java", entries.getFirst().get("name"));
    assertEquals("src/A.java", entries.getFirst().get("path"));
  }

  @Test
  void rejectsEscape() {
    ApiException err = assertThrows(ApiException.class, () -> WorkspaceBrowse.list(tmp, "../"));
    assertTrue(err.getMessage().contains("超出工作区"));
  }

  @Test
  void readsUtf8File() throws Exception {
    Files.writeString(tmp.resolve("A.java"), "class A {}\n");
    Map<String, Object> body = WorkspaceBrowse.read(tmp, "A.java");
    assertEquals("class A {}\n", body.get("text"));
    assertEquals(false, body.get("truncated"));
  }

  @Test
  void missingFileIs404() {
    ApiException err = assertThrows(ApiException.class, () -> WorkspaceBrowse.read(tmp, "nope.md"));
    assertEquals(404, err.status());
    assertTrue(err.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void binaryIsRejected() throws Exception {
    Files.write(tmp.resolve("x.bin"), new byte[] {0, 1, 2, 3});
    ApiException err = assertThrows(ApiException.class, () -> WorkspaceBrowse.read(tmp, "x.bin"));
    assertEquals(400, err.status());
    assertTrue(err.getMessage().contains("二进制"));
  }

  @Test
  void truncatesHugeFile() throws Exception {
    Files.writeString(tmp.resolve("big.txt"), "a".repeat(WorkspaceBrowse.MAX_CHARS + 20));
    Map<String, Object> body = WorkspaceBrowse.read(tmp, "big.txt");
    assertEquals(WorkspaceBrowse.MAX_CHARS, String.valueOf(body.get("text")).length());
    assertTrue((Boolean) body.get("truncated"));
  }

  @Test
  void createsFileAndDirectory() throws Exception {
    Files.createDirectories(tmp.resolve("src"));
    WorkspaceBrowse.create(tmp, "src/A.java", false);
    assertEquals("", Files.readString(tmp.resolve("src/A.java")));
    WorkspaceBrowse.create(tmp, "src/pkg", true);
    assertTrue(Files.isDirectory(tmp.resolve("src/pkg")));
  }

  @Test
  void writeBase64StoresInboxBytes() throws Exception {
    byte[] png = new byte[] {(byte) 0x89, 0x50, 0x4e, 0x47};
    String b64 = java.util.Base64.getEncoder().encodeToString(png);
    Map<String, Object> body = WorkspaceBrowse.mutate(tmp, "writeb64", "inbox/shot.png", null, b64);
    assertEquals("inbox/shot.png", body.get("path"));
    assertEquals(tmp.resolve("inbox/shot.png").toAbsolutePath().normalize().toString(), body.get("abs"));
    assertTrue(java.util.Arrays.equals(png, Files.readAllBytes(tmp.resolve("inbox/shot.png"))));
  }

  @Test
  void writeBase64RejectsOutsideInbox() {
    String b64 = java.util.Base64.getEncoder().encodeToString(new byte[] {1, 2, 3});
    ApiException err =
        assertThrows(ApiException.class, () -> WorkspaceBrowse.mutate(tmp, "writeb64", "secret.png", null, b64));
    assertEquals(400, err.status());
    assertTrue(err.getMessage().contains("inbox"));
  }

  @Test
  void writesAndRenamesAndDeletes() throws Exception {
    Files.writeString(tmp.resolve("A.java"), "old\n");
    WorkspaceBrowse.write(tmp, "A.java", "new\n");
    assertEquals("new\n", Files.readString(tmp.resolve("A.java")));
    WorkspaceBrowse.rename(tmp, "A.java", "B.java");
    assertFalse(Files.exists(tmp.resolve("A.java")));
    assertEquals("new\n", Files.readString(tmp.resolve("B.java")));
    WorkspaceBrowse.delete(tmp, "B.java");
    assertFalse(Files.exists(tmp.resolve("B.java")));
  }

  @Test
  void mutateRejectsEscapeAndExisting() throws Exception {
    Files.writeString(tmp.resolve("A.java"), "x\n");
    ApiException exists = assertThrows(ApiException.class, () -> WorkspaceBrowse.create(tmp, "A.java", false));
    assertEquals(409, exists.status());
    ApiException escape = assertThrows(ApiException.class, () -> WorkspaceBrowse.create(tmp, "../secret", false));
    assertTrue(escape.getMessage().contains("超出工作区"));
  }
}
