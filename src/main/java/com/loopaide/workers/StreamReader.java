package com.loopaide.workers;

import com.loopaide.store.Store;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
public final class StreamReader {
  @FunctionalInterface
  public interface DisplayListener {
    void onDisplay(String loopId, String workerKey, ChatDisplayEvent event);
  }

  private final Store store;
  private final List<DisplayListener> displayListeners = new CopyOnWriteArrayList<>();

  public StreamReader(Store store) {
    this.store = store;
  }

  public AutoCloseable onDisplay(DisplayListener listener) {
    if (listener == null) {
      return () -> {};
    }
    displayListeners.add(listener);
    return () -> displayListeners.remove(listener);
  }

  public List<WorkerTypes.StreamEvent> consume(
      Process process, SubAgent agent, String loopId, String workerKey) {
    return consume(process.getInputStream(), agent, loopId, workerKey);
  }

  public List<WorkerTypes.StreamEvent> consume(
      InputStream in, SubAgent agent, String loopId, String workerKey) {
    List<WorkerTypes.StreamEvent> events = new ArrayList<>();
    consume(in, agent, loopId, workerKey, events::add);
    return events;
  }

  public void consume(
      InputStream in,
      SubAgent agent,
      String loopId,
      String workerKey,
      Consumer<WorkerTypes.StreamEvent> onEvent) {
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (loopId != null && !loopId.isBlank() && workerKey != null && !workerKey.isBlank()) {
          store.appendLog(loopId, workerKey, line);
        }
        ChatDisplayParser.parse(line).ifPresent(event -> emitDisplay(loopId, workerKey, event));
        agent.parseLine(line).ifPresent(onEvent);
      }
    } catch (IOException e) {
      throw new WorkerException("读取 worker 输出失败", e);
    }
  }

  private void emitDisplay(String loopId, String workerKey, ChatDisplayEvent event) {
    for (DisplayListener listener : displayListeners) {
      try {
        listener.onDisplay(loopId, workerKey, event);
      } catch (RuntimeException ignored) {
      }
    }
  }
}
