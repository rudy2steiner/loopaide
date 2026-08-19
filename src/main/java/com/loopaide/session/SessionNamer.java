package com.loopaide.session;

@FunctionalInterface
public interface SessionNamer {
  void afterTurn(SessionRecord rec, String userText, String assistantText);

  static SessionNamer noop() {
    return (rec, userText, assistantText) -> {};
  }
}
