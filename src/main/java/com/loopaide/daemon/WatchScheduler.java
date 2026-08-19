package com.loopaide.daemon;

import com.loopaide.orchestrator.LoopService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBean(LoopService.class)
@ConditionalOnProperty(name = "loopaide.watch.enabled", havingValue = "true", matchIfMissing = true)
public class WatchScheduler {
  private final LoopService loops;

  public WatchScheduler(LoopService loops) {
    this.loops = loops;
  }

  @Scheduled(fixedDelayString = "${loopaide.watch.interval-ms:3000}")
  public void pump() {
    loops.watchOnce();
  }
}
