package com.loopaide.workers;

/** Native CLI session is gone and cannot be resumed in place. */
public final class UnrecoverableSessionException extends WorkerException {
  public UnrecoverableSessionException(String message) {
    super(message);
  }

  public UnrecoverableSessionException(String message, Throwable cause) {
    super(message, cause);
  }
}
