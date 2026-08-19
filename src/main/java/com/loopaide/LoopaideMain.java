package com.loopaide;

import com.loopaide.cli.LoopaideCli;
import com.loopaide.daemon.DaemonLogging;
import com.loopaide.store.FileStore;
import org.springframework.boot.SpringApplication;

import java.util.Arrays;

public final class LoopaideMain {
  private LoopaideMain() {}

  public static void main(String[] args) {
    if (args.length > 0 && "--daemon".equals(args[0])) {
      DaemonLogging.install(FileStore.defaultHome());
      SpringApplication.run(LoopaideApplication.class, Arrays.copyOfRange(args, 1, args.length));
      return;
    }
    int code = LoopaideCli.run(args);
    if (code != 0) {
      System.exit(code);
    }
  }
}
