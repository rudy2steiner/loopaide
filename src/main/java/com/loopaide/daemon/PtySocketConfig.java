package com.loopaide.daemon;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class PtySocketConfig implements WebSocketConfigurer {
  private final PtyHub ptyHub;

  public PtySocketConfig(PtyHub ptyHub) {
    this.ptyHub = ptyHub;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(ptyHub, "/ws/pty").setAllowedOriginPatterns("*");
  }
}
