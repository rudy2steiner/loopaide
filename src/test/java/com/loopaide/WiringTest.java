package com.loopaide;

import com.loopaide.orchestrator.DefaultLoopService;
import com.loopaide.orchestrator.LoopService;
import com.loopaide.store.FileStore;
import com.loopaide.store.Store;
import com.loopaide.workers.MainAgentRegistry;
import com.loopaide.workers.SubAgentRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "server.address=127.0.0.1")
@Import(WiringTest.TempHome.class)
class WiringTest {
  @Autowired LoopService loops;
  @Autowired SubAgentRegistry subs;
  @Autowired MainAgentRegistry mains;

  @Test
  void registriesAndOrchestratorAreWired() {
    assertInstanceOf(DefaultLoopService.class, loops);
    assertTrue(subs.find("cursor").isPresent());
    assertTrue(subs.find("codex").isPresent());
    assertTrue(subs.find("qodercli").isPresent());
    assertTrue(mains.find("cli-cursor").isPresent());
    assertTrue(mains.find("cli-codex").isPresent());
    assertTrue(mains.find("cli-qodercli").isPresent());
  }

  @TestConfiguration
  static class TempHome {
    @Bean
    @Primary
    Store testStore() {
      return new FileStore(Path.of("target", "loopaide-wiring-" + UUID.randomUUID()));
    }
  }
}
