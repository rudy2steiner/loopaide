package com.loopaide.daemon;

import com.loopaide.orchestrator.SpecStatus;

import java.util.List;

public class ApiException extends RuntimeException {
  private final int status;
  private final List<SpecStatus.Gap> gaps;

  public ApiException(int status, String message) {
    this(status, message, null);
  }

  public ApiException(int status, String message, List<SpecStatus.Gap> gaps) {
    super(message);
    this.status = status;
    this.gaps = gaps;
  }

  public int status() {
    return status;
  }

  public List<SpecStatus.Gap> gaps() {
    return gaps;
  }
}
