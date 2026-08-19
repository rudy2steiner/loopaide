package com.loopaide.cli;

public class CliException extends RuntimeException {
  public final int code;

  public CliException(String message, int code) {
    super(message);
    this.code = code;
  }
}
