package com.loopaide.orchestrator;

import java.util.List;

public record SpecStatus(boolean applyReady, List<Gap> gaps) {
  public SpecStatus {
    if (gaps == null) {
      gaps = List.of();
    }
  }

  public record Gap(String code, String message) {}
}
