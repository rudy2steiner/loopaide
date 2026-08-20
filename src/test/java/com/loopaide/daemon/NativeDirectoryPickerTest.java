package com.loopaide.daemon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeDirectoryPickerTest {
  @Test
  void passesTheInitialDirectoryAsAnArgumentAndNormalizesTheFinderResult(@TempDir Path tmp) throws Exception {
    Path initial = tmp.resolve("start folder");
    Path selected = tmp.resolve("selected folder");
    java.nio.file.Files.createDirectories(initial);
    java.nio.file.Files.createDirectories(selected);
    AtomicReference<List<String>> command = new AtomicReference<>();
    NativeDirectoryPicker picker =
        new NativeDirectoryPicker(
            "Mac OS X",
            argv -> {
              command.set(argv);
              return new NativeDirectoryPicker.CommandResult(0, selected + "/\n", "");
            });

    NativeDirectoryPicker.PickResult result = picker.pick(initial.toString());

    assertEquals(selected.toAbsolutePath().normalize().toString(), result.path());
    assertFalse(result.cancelled());
    assertEquals(initial.toAbsolutePath().normalize().toString(), command.get().getLast());
  }

  @Test
  void treatsFinderCancellationAsAQuietResult(@TempDir Path tmp) {
    NativeDirectoryPicker picker =
        new NativeDirectoryPicker(
            "Mac OS X",
            argv -> new NativeDirectoryPicker.CommandResult(0, "__LOOPAIDE_CANCELLED__\n", ""));

    NativeDirectoryPicker.PickResult result = picker.pick(tmp.toString());

    assertTrue(result.cancelled());
    assertEquals("", result.path());
  }
}
