package com.loopaide.daemon;

import com.loopaide.store.Loop;
import com.loopaide.store.Store;
import com.loopaide.workers.AgentIoArchive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AgentIoController {
  private final Store store;

  public AgentIoController(Store store) {
    this.store = store;
  }

  @GetMapping("/api/agent-io")
  public Map<String, Object> agentIo(
      @RequestParam(value = "loopId", required = false) String loopId,
      @RequestParam(value = "taskId", required = false) String taskId) {
    Loop loop = loopByIdOrCurrent(loopId);
    List<String> lines = store.readLog(loop.getId(), AgentIoArchive.KEY);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("loopId", loop.getId());
    body.put("taskId", blankToNull(taskId));
    body.put("events", AgentIoArchive.parse(lines, blankToNull(taskId)));
    return body;
  }

  private Loop loopByIdOrCurrent(String loopId) {
    if (loopId == null || loopId.isBlank()) {
      String id = store.currentId().orElseThrow(() -> new ApiException(400, "没有活动 loop"));
      return store.get(id).orElseThrow(() -> new ApiException(404, "找不到 loop " + id));
    }
    return store.get(loopId).orElseThrow(() -> new ApiException(404, "找不到 loop"));
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
