package com.loopaide.daemon;

import com.loopaide.store.Store;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

@Component
public class PidFileLifecycle implements ApplicationRunner, DisposableBean {
  private final Store store;
  private final PtyHub ptyHub;
  private Path pidFile;

  public PidFileLifecycle(Store store, PtyHub ptyHub) {
    this.store = store;
    this.ptyHub = ptyHub;
  }

  @Override
  public void run(ApplicationArguments args) {
    pidFile = PidFiles.pidFile(store);
    PidFiles.write(pidFile);
  }

  @Override
  public void destroy() {
    ptyHub.close();
    if (pidFile != null) {
      PidFiles.delete(pidFile);
    }
  }
}
