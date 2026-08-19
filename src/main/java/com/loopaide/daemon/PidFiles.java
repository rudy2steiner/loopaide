package com.loopaide.daemon;

import com.loopaide.store.FileStore;
import com.loopaide.store.Store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class PidFiles {
  private PidFiles() {}

  static Path pidFile(Store store) {
    Path home = store instanceof FileStore fs ? fs.home() : FileStore.defaultHome();
    return home.resolve("loopaide.pid");
  }

  static void write(Path pidFile) {
    try {
      Files.createDirectories(pidFile.getParent());
      Files.writeString(pidFile, ProcessHandle.current().pid() + "\n", StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("写入 pid 文件失败", e);
    }
  }

  static void delete(Path pidFile) {
    try {
      Files.deleteIfExists(pidFile);
    } catch (IOException ignored) {
    }
  }
}
