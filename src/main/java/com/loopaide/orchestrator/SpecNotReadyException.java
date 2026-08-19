package com.loopaide.orchestrator;

import java.util.stream.Collectors;

public final class SpecNotReadyException extends IllegalArgumentException {
  private final SpecStatus specStatus;

  public SpecNotReadyException(SpecStatus specStatus) {
    super(format(specStatus));
    this.specStatus = specStatus;
  }

  public SpecStatus specStatus() {
    return specStatus;
  }

  private static String format(SpecStatus status) {
    if (status == null || status.gaps() == null || status.gaps().isEmpty()) {
      return "尚未达到 Apply 条件";
    }
    return status.gaps().stream().map(SpecStatus.Gap::message).collect(Collectors.joining("；"));
  }
}
