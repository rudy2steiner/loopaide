package com.loopaide.workers;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WorkersBeans {
  @Bean
  SubAgentRegistry subAgentRegistry(WorkersConfig config) {
    return config.subAgents();
  }

  @Bean
  MainAgentRegistry mainAgentRegistry(WorkersConfig config) {
    return config.mainAgents();
  }
}
