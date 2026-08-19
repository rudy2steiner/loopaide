package com.loopaide.daemon;

import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Opens the Cursor IDE binary as an editor. Never starts IDE Agent. */
@Component
public class CursorOpener {
  public void open(Path cwd, String relativeFile, Integer line) {
    String bin = findBinary("cursor");
    if (bin == null) {
      throw new ApiException(400, "未找到 cursor，请先安装 Cursor IDE");
    }
    Path root = cwd.toAbsolutePath().normalize();
    List<String> cmd = command(bin, root, relativeFile, line);
    start(cmd, root);
  }

  static List<String> command(String bin, Path cwd, String relativeFile, Integer line) {
    Path root = cwd.toAbsolutePath().normalize();
    if (relativeFile == null || relativeFile.isBlank()) {
      return List.of(bin, root.toString());
    }
    Path resolved = root.resolve(relativeFile).normalize();
    if (!resolved.startsWith(root)) {
      throw new ApiException(400, "路径必须在任务工作目录内");
    }
    String loc = line == null ? resolved.toString() : resolved + ":" + line;
    return List.of(bin, "-g", loc);
  }

  protected String findBinary(String name) {
    String path = System.getenv("PATH");
    if (path == null || path.isBlank()) {
      return null;
    }
    for (String dir : path.split(File.pathSeparator)) {
      if (dir.isBlank()) {
        continue;
      }
      Path candidate = Path.of(dir, name);
      if (Files.isExecutable(candidate) && Files.isRegularFile(candidate)) {
        return candidate.toAbsolutePath().toString();
      }
    }
    return null;
  }

  protected void start(List<String> cmd, Path cwd) {
    try {
      new ProcessBuilder(cmd)
          .directory(cwd.toFile())
          .redirectOutput(ProcessBuilder.Redirect.DISCARD)
          .redirectError(ProcessBuilder.Redirect.DISCARD)
          .start();
    } catch (IOException e) {
      throw new ApiException(400, "无法启动 Cursor：" + e.getMessage());
    }
  }
}
