package com.loopaide.daemon;

import com.loopaide.session.SessionChatRunner;
import com.loopaide.session.SessionRecord;
import com.loopaide.session.SessionStore;
import com.loopaide.workers.SubAgentRegistry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class SessionApiController {
  private final SessionStore sessions;
  private final SubAgentRegistry subs;
  private final SessionChatRunner runner;

  public SessionApiController(SessionStore sessions, SubAgentRegistry subs, SessionChatRunner runner) {
    this.sessions = sessions;
    this.subs = subs;
    this.runner = runner;
  }

  @GetMapping("/api/sessions")
  public Map<String, Object> list() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("sessions", sessions.listWithActivity());
    return body;
  }

  @PostMapping("/api/sessions")
  public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
    String kind = require(str(body, "kind"), "请提供 kind");
    subs.get(kind);
    SessionRecord rec = runner.create(kind, str(body, "cwd"), str(body, "mode"), str(body, "model"));
    return sessionBody(rec);
  }

  @PostMapping("/api/sessions/stop")
  public Map<String, Object> stop(@RequestBody(required = false) Map<String, Object> body) {
    String workerId = require(str(body, "workerId"), "请提供 workerId");
    runner.stop(workerId);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("workerId", workerId);
    out.put("stopped", true);
    return out;
  }

  @PostMapping("/api/sessions/rename")
  public Map<String, Object> rename(@RequestBody(required = false) Map<String, Object> body) {
    String workerId = require(str(body, "workerId"), "请提供 workerId");
    String title = require(str(body, "title"), "请提供 title");
    return sessionBody(sessions.rename(workerId, title));
  }

  @PostMapping("/api/sessions/delete")
  public Map<String, Object> delete(@RequestBody(required = false) Map<String, Object> body) {
    String workerId = require(str(body, "workerId"), "请提供 workerId");
    runner.stop(workerId);
    sessions.delete(workerId);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("workerId", workerId);
    out.put("deleted", true);
    return out;
  }

  @PostMapping("/api/sessions/cwd")
  public Map<String, Object> setCwd(@RequestBody(required = false) Map<String, Object> body) {
    String workerId = require(str(body, "workerId"), "请提供 workerId");
    // An empty cwd explicitly unbinds a session from its workspace. A missing
    // cwd is still rejected so malformed requests remain visible to clients.
    Object rawCwd = body == null ? null : body.get("cwd");
    if (rawCwd == null) throw new ApiException(400, "请选择工作区");
    String cwd = rawCwd.toString().trim();
    return sessionBody(sessions.setCwd(workerId, cwd));
  }

  private static Map<String, Object> sessionBody(SessionRecord rec) {
    Map<String, Object> row = new LinkedHashMap<>();
    String workerId =
        rec.workerId() == null || rec.workerId().isBlank() ? rec.pending() : rec.workerId();
    row.put("workerId", workerId == null ? "" : workerId);
    row.put("kind", rec.kind());
    row.put("cwd", rec.cwd());
    row.put("createdAt", rec.createdAt());
    row.put("lastAt", rec.lastAt());
    if (rec.pending() != null && !rec.pending().isBlank()) {
      row.put("pending", rec.pending());
    }
    if (rec.title() != null && !rec.title().isBlank()) {
      row.put("title", rec.title());
    }
    return row;
  }

  private static String require(String value, String error) {
    if (value == null || value.isBlank()) {
      throw new ApiException(400, error);
    }
    return value;
  }

  private static String str(Map<String, Object> body, String... keys) {
    if (body == null) {
      return null;
    }
    for (String key : keys) {
      Object v = body.get(key);
      if (v != null && !v.toString().isBlank()) {
        return v.toString().trim();
      }
    }
    return null;
  }
}
