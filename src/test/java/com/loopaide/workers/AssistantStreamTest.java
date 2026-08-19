package com.loopaide.workers;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssistantStreamTest {
  @Test
  void sameIdDeltasAccumulateAndRetryDoesNotRewrite() {
    AssistantStream stream = new AssistantStream();
    for (String token : List.of("Hi", " —", " what", " would", " you", " like", " to", " work", " on", "?")) {
      assertTrue(stream.onDelta(token).isPresent());
    }
    assertEquals("Hi — what would you like to work on?", stream.text());
    stream.onComplete("Hi — what would you like to work on?");
    stream.onRetry();
    assertEquals(Optional.empty(), stream.onDelta("Hi"));
    stream.onComplete("Hi again. What can I help you with?");
    assertEquals("Hi — what would you like to work on?", stream.text());
  }

  @Test
  void toolUnsealsSoLaterGenerationAppends() {
    AssistantStream stream = new AssistantStream();
    stream.onDelta("I'll start");
    stream.onComplete("I'll start");
    stream.onTool();
    stream.onDelta("Hi?");
    stream.onComplete("Hi?");
    assertEquals("I'll start\nHi?", stream.text());
  }

  @Test
  void duplicateDeltaIsIgnored() {
    AssistantStream stream = new AssistantStream();
    assertEquals("Hi", stream.onDelta("Hi").orElseThrow());
    assertEquals(Optional.empty(), stream.onDelta("Hi"));
    assertEquals("Hi", stream.text());
  }

  @Test
  void finalSnapshotReplacesMismatchedStreamingPreamble() {
    AssistantStream stream = new AssistantStream();
    stream.onDelta("Reading the required skill instructions first, then I’ll respond. ");
    stream.onDelta("hello!");
    stream.onComplete("hello! What can I help you with today?");
    assertEquals("hello! What can I help you with today?", stream.text());
  }
}
