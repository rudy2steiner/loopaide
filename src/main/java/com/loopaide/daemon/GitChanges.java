package com.loopaide.daemon;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** git status/diff in a task cwd. Never reads Cursor/Codex session files. */
final class GitChanges {
  private GitChanges() {}

  static Map<String, Object> inspect(Path cwd) {
    Path abs = cwd.toAbsolutePath().normalize();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("cwd", abs.toString());
    out.put("files", List.of());
    out.put("diff", "");
    ExecResult inside = exec(abs, "git", "rev-parse", "--is-inside-work-tree");
    if (inside == null || inside.exit != 0 || !"true".equals(inside.out.trim())) {
      out.put("message", "该目录不是 git 仓库");
      return out;
    }
    ExecResult status = exec(abs, "git", "status", "--porcelain", "-uall");
    List<Map<String, String>> files = new ArrayList<>();
    if (status != null) {
      for (String line : status.out.split("\n")) {
        if (line.isBlank()) {
          continue;
        }
        String path = line.length() >= 3 ? line.substring(3).trim() : line.trim();
        int arrow = path.lastIndexOf(" -> ");
        if (arrow >= 0) {
          path = path.substring(arrow + 4);
        }
        Map<String, String> row = new LinkedHashMap<>();
        row.put("status", line.length() >= 2 ? line.substring(0, 2) : line);
        row.put("path", path);
        files.add(row);
      }
    }
    out.put("files", files);
    ExecResult diff = exec(abs, "git", "diff", "HEAD");
    out.put("diff", diff == null ? "" : diff.out);
    return out;
  }

  static Map<String, Object> file(Path cwd, String relPath) {
    Path abs = cwd.toAbsolutePath().normalize();
    Path target = WorkspaceBrowse.resolve(abs, relPath);
    String rel = abs.relativize(target).toString().replace('\\', '/');
    if (rel.isBlank() || ".".equals(rel)) {
      throw new ApiException(400, "请提供文件路径");
    }
    String original = "";
    ExecResult show = exec(abs, "git", "show", "HEAD:" + rel);
    if (show != null && show.exit == 0) {
      original = show.out;
      if (original.length() > WorkspaceBrowse.MAX_CHARS) {
        original = original.substring(0, WorkspaceBrowse.MAX_CHARS);
      }
    }
    String modified = "";
    boolean truncated = original.length() >= WorkspaceBrowse.MAX_CHARS;
    try {
      Map<String, Object> body = WorkspaceBrowse.read(abs, rel);
      modified = String.valueOf(body.get("text"));
      truncated = truncated || Boolean.TRUE.equals(body.get("truncated"));
    } catch (ApiException e) {
      if (e.status() != 404) {
        throw e;
      }
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("path", rel);
    out.put("original", original);
    out.put("modified", modified);
    out.put("truncated", truncated);
    return out;
  }

  private static ExecResult exec(Path cwd, String... cmd) {
    try {
      Process p =
          new ProcessBuilder(cmd)
              .directory(cwd.toFile())
              .redirectErrorStream(true)
              .start();
      byte[] bytes = p.getInputStream().readAllBytes();
      if (!p.waitFor(15, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return null;
      }
      return new ExecResult(p.exitValue(), new String(bytes, StandardCharsets.UTF_8));
    } catch (IOException e) {
      return null;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  private record ExecResult(int exit, String out) {}
}
