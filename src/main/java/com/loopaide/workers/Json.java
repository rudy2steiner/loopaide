package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Optional;

final class Json {
  static final ObjectMapper MAPPER = new ObjectMapper();

  private Json() {}

  static Optional<JsonNode> object(String line) {
    if (line == null || line.isBlank()) {
      return Optional.empty();
    }
    try {
      JsonNode node = MAPPER.readTree(line);
      return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
    } catch (Exception ignored) {
      return Optional.empty();
    }
  }

  static Optional<JsonNode> firstObject(String text) {
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    try {
      JsonNode node = MAPPER.readTree(MAPPER.getFactory().createParser(text));
      return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
    } catch (Exception ignored) {
      return Optional.empty();
    }
  }

  static String text(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isTextual()) {
      return node.asText();
    }
    return node.toString();
  }

  static String field(JsonNode node, String name) {
    if (node == null) {
      return null;
    }
    String value = node.path(name).asText("");
    return value.isBlank() ? null : value;
  }
}
