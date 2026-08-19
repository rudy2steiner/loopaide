package com.loopaide.workers;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** In-memory live print-mode pid for the main agent, so stop can signal without the chat() lock. */
public final class LiveMainTurns {
  private record Slot(long pid, AtomicBoolean stopped) {}

  private static final ConcurrentHashMap<String, Slot> LIVE = new ConcurrentHashMap<>();

  private LiveMainTurns() {}

  public static void attach(String loopId, long pid) {
    if (loopId == null || loopId.isBlank()) {
      return;
    }
    LIVE.put(loopId, new Slot(pid, new AtomicBoolean(false)));
  }

  public static void detach(String loopId, long pid) {
    if (loopId == null || loopId.isBlank()) {
      return;
    }
    LIVE.compute(loopId, (id, slot) -> slot != null && slot.pid == pid ? null : slot);
  }

  /** SIGTERM the live main turn. Must not take the orchestrator lock. */
  public static boolean signal(String loopId) {
    if (loopId == null || loopId.isBlank()) {
      return false;
    }
    Slot slot = LIVE.get(loopId);
    if (slot == null) {
      return false;
    }
    slot.stopped.set(true);
    ProcessHandle.of(slot.pid).ifPresent(ProcessHandle::destroy);
    return true;
  }

  public static boolean signaled(String loopId) {
    if (loopId == null || loopId.isBlank()) {
      return false;
    }
    Slot slot = LIVE.get(loopId);
    return slot != null && slot.stopped.get();
  }
}
