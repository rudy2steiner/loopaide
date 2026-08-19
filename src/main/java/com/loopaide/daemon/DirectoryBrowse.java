package com.loopaide.daemon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only directory picker data for the localhost web console. */
final class DirectoryBrowse {
  private DirectoryBrowse() {}

  static Map<String, Object> list(String requested) {
    Path dir =
        requested == null || requested.isBlank()
            ? Path.of(System.getProperty("user.home"))
            : Path.of(requested);
    dir = dir.toAbsolutePath().normalize();
    if (!Files.isDirectory(dir)) {
      throw new ApiException(400, "不是有效目录: " + dir);
    }
    try (var stream = Files.list(dir)) {
      List<Map<String, String>> children =
          stream
              .filter(Files::isDirectory)
              .filter(path -> !path.getFileName().toString().startsWith("."))
              .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase()))
              .map(
                  path -> {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("name", path.getFileName().toString());
                    row.put("path", path.toAbsolutePath().normalize().toString());
                    return row;
                  })
              .toList();
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("path", dir.toString());
      out.put("parent", dir.getParent() == null ? "" : dir.getParent().toString());
      out.put("directories", children);
      return out;
    } catch (IOException e) {
      throw new ApiException(400, "无法列出目录: " + dir);
    }
  }
}
