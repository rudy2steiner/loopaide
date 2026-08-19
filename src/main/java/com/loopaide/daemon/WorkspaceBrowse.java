package com.loopaide.daemon;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One-level listing and file preview/mutation under a loop cwd. */
final class WorkspaceBrowse {
  static final int MAX_CHARS = 200_000;
  static final int MAX_BYTES = 8 * 1024 * 1024;
  private static final int MAX_ENTRIES = 500;
  private static final int SNIFF = 8192;
  private static final Set<String> SKIP =
      Set.of("node_modules", ".git", "dist", "build", "target", ".idea", ".DS_Store");

  private static final int MAX_SEARCH_VISIT = 8000;
  private static final int MAX_SEARCH_HITS = 80;

  private WorkspaceBrowse() {}

  static Map<String, Object> list(Path cwd, String relDir) {
    Path root = abs(cwd);
    Path dir = resolve(root, relDir);
    if (!Files.isDirectory(dir)) {
      throw new ApiException(400, "不是目录: " + display(relDir));
    }
    List<Map<String, Object>> entries = new ArrayList<>();
    try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
      for (Path child : stream) {
        String name = child.getFileName().toString();
        if (SKIP.contains(name)) {
          continue;
        }
        boolean isDir = Files.isDirectory(child);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", name);
        row.put("path", root.relativize(child).toString().replace('\\', '/'));
        row.put("dir", isDir);
        entries.add(row);
        if (entries.size() >= MAX_ENTRIES) {
          break;
        }
      }
    } catch (IOException e) {
      throw new ApiException(400, "无法列出目录: " + display(relDir));
    }
    entries.sort(
        Comparator.<Map<String, Object>, Boolean>comparing(row -> !Boolean.TRUE.equals(row.get("dir")))
            .thenComparing(row -> String.valueOf(row.get("name")), String.CASE_INSENSITIVE_ORDER));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("cwd", root.toString());
    out.put("path", display(relDir));
    out.put("entries", entries);
    return out;
  }

  static Map<String, Object> search(Path cwd, String query) {
    String q = query == null ? "" : query.trim();
    if (q.isBlank()) {
      throw new ApiException(400, "请提供搜索关键字");
    }
    Path root = abs(cwd);
    List<String> tokens = tokens(q);
    List<Hit> hits = new ArrayList<>();
    ArrayDeque<Path> queue = new ArrayDeque<>();
    queue.add(root);
    int visited = 0;
    try {
      while (!queue.isEmpty() && visited < MAX_SEARCH_VISIT) {
        Path dir = queue.removeFirst();
        if (!Files.isDirectory(dir)) {
          continue;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
          for (Path child : stream) {
            visited++;
            if (visited > MAX_SEARCH_VISIT) {
              break;
            }
            String name = child.getFileName().toString();
            if (SKIP.contains(name)) {
              continue;
            }
            if (Files.isDirectory(child)) {
              queue.addLast(child);
              continue;
            }
            String rel = root.relativize(child).toString().replace('\\', '/');
            int score = matchScore(rel, name, tokens);
            if (score < 0) {
              continue;
            }
            hits.add(new Hit(rel, name, score));
          }
        }
      }
    } catch (IOException e) {
      throw new ApiException(400, "无法搜索工作区");
    }
    hits.sort(
        Comparator.comparingInt(Hit::score)
            .thenComparingInt(hit -> hit.path().length())
            .thenComparing(Hit::path, String.CASE_INSENSITIVE_ORDER));
    List<Map<String, Object>> entries = new ArrayList<>();
    for (Hit hit : hits) {
      if (entries.size() >= MAX_SEARCH_HITS) {
        break;
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("name", hit.name());
      row.put("path", hit.path());
      row.put("dir", false);
      entries.add(row);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("cwd", root.toString());
    out.put("query", q);
    out.put("entries", entries);
    return out;
  }

  static int matchScore(String path, String name, List<String> tokens) {
    if (tokens.isEmpty()) {
      return -1;
    }
    String pathLower = path.toLowerCase(Locale.ROOT);
    String nameLower = name.toLowerCase(Locale.ROOT);
    for (String token : tokens) {
      if (!pathLower.contains(token)) {
        return -1;
      }
    }
    String primary = tokens.getLast();
    if (nameLower.equals(primary)) {
      return 0;
    }
    if (nameLower.startsWith(primary)) {
      return 1;
    }
    if (nameLower.contains(primary)) {
      return 2;
    }
    return 3;
  }

  private static List<String> tokens(String query) {
    List<String> out = new ArrayList<>();
    for (String part : query.toLowerCase(Locale.ROOT).split("\\s+")) {
      if (!part.isBlank()) {
        out.add(part);
      }
    }
    return out;
  }

  private record Hit(String path, String name, int score) {}

  static Map<String, Object> read(Path cwd, String relPath) {
    Path root = abs(cwd);
    if (relPath == null || relPath.isBlank()) {
      throw new ApiException(400, "请提供文件路径");
    }
    Path file = resolve(root, relPath);
    if (!Files.isRegularFile(file)) {
      throw new ApiException(404, "找不到文件: " + display(relPath));
    }
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      throw new ApiException(400, "无法读取文件: " + display(relPath));
    }
    if (looksBinary(bytes)) {
      throw new ApiException(400, "无法预览二进制文件: " + display(relPath));
    }
    String text = decodeUtf8(bytes, display(relPath));
    boolean truncated = text.length() > MAX_CHARS;
    if (truncated) {
      text = text.substring(0, MAX_CHARS);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("cwd", root.toString());
    out.put("path", display(relPath));
    out.put("text", text);
    out.put("truncated", truncated);
    return out;
  }

  static Map<String, Object> mutate(Path cwd, String op, String path, String to, String text) {
    if (op == null || op.isBlank()) {
      throw new ApiException(400, "请提供文件操作");
    }
    return switch (op) {
      case "create" -> create(cwd, path, false);
      case "mkdir" -> create(cwd, path, true);
      case "write" -> write(cwd, path, text);
      case "writeb64" -> writeBase64(cwd, path, text);
      case "rename" -> rename(cwd, path, to);
      case "delete" -> delete(cwd, path);
      case "reveal" -> reveal(cwd, path);
      default -> throw new ApiException(400, "未知文件操作: " + op);
    };
  }

  static Map<String, Object> create(Path cwd, String relPath, boolean dir) {
    Path target = requirePath(cwd, relPath);
    if (Files.exists(target)) {
      throw new ApiException(409, "已存在: " + display(relPath));
    }
    try {
      if (dir) {
        Files.createDirectories(target);
      } else {
        Path parent = target.getParent();
        if (parent != null && !Files.isDirectory(parent)) {
          throw new ApiException(400, "父目录不存在: " + display(relPath));
        }
        Files.createFile(target);
      }
    } catch (ApiException e) {
      throw e;
    } catch (IOException e) {
      throw new ApiException(400, "无法创建: " + display(relPath));
    }
    return ok(cwd, relPath);
  }

  static Map<String, Object> writeBase64(Path cwd, String relPath, String encoded) {
    String rel = display(relPath);
    if (rel.contains("..") || !rel.startsWith("inbox/") || rel.equals("inbox/")) {
      throw new ApiException(400, "图片只能写到 inbox/");
    }
    if (encoded == null || encoded.isBlank()) {
      throw new ApiException(400, "请提供图片内容");
    }
    String payload = encoded.trim();
    int marker = payload.indexOf("base64,");
    if (payload.startsWith("data:") && marker >= 0) {
      payload = payload.substring(marker + "base64,".length());
    }
    byte[] bytes;
    try {
      bytes = java.util.Base64.getDecoder().decode(payload);
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, "图片内容无效");
    }
    if (bytes.length > MAX_BYTES) {
      throw new ApiException(400, "图片过大");
    }
    Path target = requirePath(cwd, rel);
    try {
      Path parent = target.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.write(target, bytes);
    } catch (IOException e) {
      throw new ApiException(400, "无法写入: " + rel);
    }
    Map<String, Object> out = ok(cwd, rel);
    out.put("abs", target.toAbsolutePath().normalize().toString());
    return out;
  }

  static Map<String, Object> write(Path cwd, String relPath, String text) {
    Path target = requirePath(cwd, relPath);
    try {
      Path parent = target.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.writeString(target, text == null ? "" : text, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new ApiException(400, "无法写入: " + display(relPath));
    }
    return ok(cwd, relPath);
  }

  static Map<String, Object> rename(Path cwd, String from, String to) {
    Path src = requirePath(cwd, from);
    Path dest = requirePath(cwd, to);
    if (!Files.exists(src)) {
      throw new ApiException(404, "找不到文件: " + display(from));
    }
    if (Files.exists(dest)) {
      throw new ApiException(409, "已存在: " + display(to));
    }
    try {
      Files.move(src, dest);
    } catch (IOException e) {
      throw new ApiException(400, "无法重命名: " + display(from));
    }
    return ok(cwd, to);
  }

  static Map<String, Object> delete(Path cwd, String relPath) {
    if (relPath == null || relPath.isBlank()) {
      throw new ApiException(400, "不能删除工作区根目录");
    }
    Path target = requirePath(cwd, relPath);
    if (!Files.exists(target)) {
      throw new ApiException(404, "找不到文件: " + display(relPath));
    }
    try {
      if (Files.isDirectory(target)) {
        try (var walk = Files.walk(target)) {
          walk.sorted(Comparator.reverseOrder())
              .forEach(
                  p -> {
                    try {
                      Files.delete(p);
                    } catch (IOException e) {
                      throw new ApiException(400, "无法删除: " + display(relPath));
                    }
                  });
        }
      } else {
        Files.delete(target);
      }
    } catch (ApiException e) {
      throw e;
    } catch (IOException e) {
      throw new ApiException(400, "无法删除: " + display(relPath));
    }
    return ok(cwd, relPath);
  }

  static Map<String, Object> reveal(Path cwd, String relPath) {
    Path target = relPath == null || relPath.isBlank() ? abs(cwd) : resolve(cwd, relPath);
    if (!Files.exists(target)) {
      throw new ApiException(404, "找不到文件: " + display(relPath));
    }
    List<String> cmd = revealCommand(target);
    try {
      new ProcessBuilder(cmd).start();
    } catch (IOException e) {
      throw new ApiException(400, "无法在文件管理器中显示");
    }
    return ok(cwd, display(relPath));
  }

  static List<String> revealCommand(Path target) {
    String os = System.getProperty("os.name", "").toLowerCase();
    String loc = target.toAbsolutePath().normalize().toString();
    if (os.contains("mac")) {
      return List.of("open", "-R", loc);
    }
    if (os.contains("win")) {
      return List.of("explorer", "/select,", loc);
    }
    Path parent = target.getParent();
    return List.of("xdg-open", parent != null ? parent.toString() : loc);
  }

  private static Path requirePath(Path cwd, String relPath) {
    if (relPath == null || relPath.isBlank()) {
      throw new ApiException(400, "请提供文件路径");
    }
    return resolve(cwd, relPath);
  }

  private static Map<String, Object> ok(Path cwd, String relPath) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("cwd", abs(cwd).toString());
    out.put("path", display(relPath));
    out.put("ok", true);
    return out;
  }

  static Path resolve(Path cwd, String rel) {
    Path root = abs(cwd);
    String raw = rel == null ? "" : rel.trim();
    if (raw.startsWith("/") || raw.startsWith("~") || raw.matches("^[A-Za-z]:.*")) {
      throw new ApiException(400, "引用路径超出工作区: " + raw);
    }
    Path target = root.resolve(raw).normalize();
    if (!target.startsWith(root)) {
      throw new ApiException(400, "引用路径超出工作区: " + display(rel));
    }
    return target;
  }

  private static Path abs(Path cwd) {
    if (cwd == null) {
      throw new ApiException(400, "没有工作区目录");
    }
    return cwd.toAbsolutePath().normalize();
  }

  private static String display(String rel) {
    return rel == null ? "" : rel.replace('\\', '/');
  }

  private static boolean looksBinary(byte[] bytes) {
    int n = Math.min(bytes.length, SNIFF);
    for (int i = 0; i < n; i++) {
      if (bytes[i] == 0) {
        return true;
      }
    }
    return false;
  }

  private static String decodeUtf8(byte[] bytes, String rel) {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    } catch (CharacterCodingException e) {
      throw new ApiException(400, "无法按文本读取: " + rel);
    }
  }
}
