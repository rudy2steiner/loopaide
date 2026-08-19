package com.loopaide.workers;

import com.loopaide.store.Store;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class StreamReaderTest {
  @Test
  void appendsRawLinesAndIgnoresUnknownTypes() {
    Store store = mock(Store.class);
    StreamReader reader = new StreamReader(store);
    CursorSubAgent agent = new CursorSubAgent("/none");
    String body =
        "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"abc\"}\n"
            + "{\"type\":\"unknown\"}\n"
            + "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}\n";
    List<WorkerTypes.StreamEvent> events =
        reader.consume(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), agent, "L1", "main");
    verify(store, times(1))
        .appendLog("L1", "main", "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"abc\"}");
    verify(store, times(1)).appendLog("L1", "main", "{\"type\":\"unknown\"}");
    verify(store, times(1))
        .appendLog("L1", "main", "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false}");
    assertEquals(2, events.size());
    assertEquals("abc", events.getFirst().nativeSessionId());
    assertEquals(true, events.get(1).terminalSuccess());
  }
}
