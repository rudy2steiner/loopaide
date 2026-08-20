package com.loopaide.workers;

import java.io.IOException;

public interface PersistentSession {
  void send(String prompt) throws IOException;

  String nextLine() throws IOException;

  boolean isAlive();

  /** Returns the provider's native session ID when it is available before the first event. */
  default String nativeSessionId() {
    return "";
  }

  /** Stops the active request while retaining a reusable persistent session when possible. */
  default void interrupt() throws IOException {
    close();
  }

  void close();
}
