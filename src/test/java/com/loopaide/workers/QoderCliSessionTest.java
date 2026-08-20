package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QoderCliSessionTest {
  @Test
  void initResponseWithNestedRequestIdMatches() {
    // qodercli 把 request_id 放在 response.request_id（协议 1.2.0 实测）
    String line =
        "{\"type\":\"control_response\",\"response\":{\"subtype\":\"success\",\"request_id\":\"init-1\",\"response\":{}}}";
    JsonNode node = Json.object(line).orElseThrow();
    assertTrue(QoderCliSession.matchesInit(node), "nested request_id 应匹配 init-1");
  }

  @Test
  void initResponseWithTopLevelRequestIdAlsoMatches() {
    String line = "{\"type\":\"control_response\",\"request_id\":\"init-1\",\"response\":{\"subtype\":\"success\"}}";
    JsonNode node = Json.object(line).orElseThrow();
    assertTrue(QoderCliSession.matchesInit(node));
  }

  @Test
  void otherResponseDoesNotMatch() {
    String line = "{\"type\":\"control_response\",\"response\":{\"subtype\":\"success\",\"request_id\":\"other\"}}";
    JsonNode node = Json.object(line).orElseThrow();
    assertFalse(QoderCliSession.matchesInit(node));
  }
}
