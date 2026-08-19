package com.loopaide.daemon;

import com.loopaide.orchestrator.SpecNotReadyException;
import com.loopaide.store.StoreException;
import com.loopaide.workers.UnknownKindException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, Object>> api(ApiException e) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", e.getMessage());
    if (e.gaps() != null) {
      body.put("gaps", e.gaps());
    }
    return ResponseEntity.status(e.status()).body(body);
  }

  @ExceptionHandler(SpecNotReadyException.class)
  public ResponseEntity<Map<String, Object>> specNotReady(SpecNotReadyException e) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", e.getMessage());
    body.put("gaps", e.specStatus().gaps());
    return ResponseEntity.badRequest().body(body);
  }

  @ExceptionHandler({IllegalArgumentException.class, UnknownKindException.class, StoreException.class})
  public ResponseEntity<Map<String, String>> badRequest(RuntimeException e) {
    String msg = e.getMessage() == null || e.getMessage().isBlank() ? "请求无效" : e.getMessage();
    return ResponseEntity.badRequest().body(Map.of("error", msg));
  }
}
