package com.loopaide.workers;

import java.io.IOException;

public interface PersistentSession {
  void send(String prompt) throws IOException;

  String nextLine() throws IOException;

  boolean isAlive();

  void close();
}
