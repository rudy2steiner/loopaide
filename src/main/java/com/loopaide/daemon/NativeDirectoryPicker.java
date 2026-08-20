package com.loopaide.daemon;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Opens the platform directory chooser used to bind a workspace. */
@Component
final class NativeDirectoryPicker {
  private static final String CANCELLED = "__LOOPAIDE_CANCELLED__";

  @FunctionalInterface
  interface CommandRunner {
    CommandResult run(List<String> argv) throws IOException, InterruptedException;
  }

  record CommandResult(int exitCode, String stdout, String stderr) {}

  record PickResult(String path, boolean cancelled) {}

  private final String osName;
  private final CommandRunner runner;

  NativeDirectoryPicker() {
    this(System.getProperty("os.name", ""), NativeDirectoryPicker::runCommand);
  }

  NativeDirectoryPicker(String osName, CommandRunner runner) {
    this.osName = osName == null ? "" : osName;
    this.runner = runner;
  }

  PickResult pick(String requested) {
    if (!osName.toLowerCase().contains("mac")) {
      throw new ApiException(501, "当前系统不支持 Finder 目录选择");
    }
    Path initial = initialDirectory(requested);
    List<String> command =
        List.of(
            "osascript",
            "-e", "on run argv",
            "-e", "set startFolder to (POSIX file (item 1 of argv)) as alias",
            "-e", "try",
            "-e", "set pickedFolder to choose folder with prompt \"选择工作区\" default location startFolder",
            "-e", "return POSIX path of pickedFolder",
            "-e", "on error number -128",
            "-e", "return \"" + CANCELLED + "\"",
            "-e", "end try",
            "-e", "end run",
            initial.toString());
    try {
      CommandResult result = runner.run(command);
      String output = result.stdout().trim();
      if (CANCELLED.equals(output)) return new PickResult("", true);
      if (result.exitCode() != 0) {
        throw new ApiException(500, "无法打开 Finder 目录选择器");
      }
      Path selected = Path.of(output).toAbsolutePath().normalize();
      if (!Files.isDirectory(selected)) {
        throw new ApiException(400, "选择的工作区不是有效目录: " + selected);
      }
      return new PickResult(selected.toString(), false);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(500, "Finder 目录选择已中断");
    } catch (IOException | RuntimeException e) {
      if (e instanceof ApiException api) throw api;
      throw new ApiException(500, "无法打开 Finder 目录选择器");
    }
  }

  private static Path initialDirectory(String requested) {
    if (requested != null && !requested.isBlank()) {
      Path candidate = Path.of(requested).toAbsolutePath().normalize();
      if (Files.isDirectory(candidate)) return candidate;
    }
    return Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
  }

  private static CommandResult runCommand(List<String> argv) throws IOException, InterruptedException {
    Process process = new ProcessBuilder(argv).start();
    int exitCode = process.waitFor();
    String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    return new CommandResult(exitCode, stdout, stderr);
  }
}
