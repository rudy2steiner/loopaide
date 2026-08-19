package com.loopaide.daemon;

import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.server.ConfigurableServletWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.InetAddress;
import java.net.UnknownHostException;

@Configuration
public class DaemonConfig {
  @Bean
  WebServerFactoryCustomizer<ConfigurableServletWebServerFactory> localhostOnly() {
    return factory -> {
      try {
        factory.setAddress(InetAddress.getByName("127.0.0.1"));
      } catch (UnknownHostException e) {
        throw new IllegalStateException(e);
      }
    };
  }
}
