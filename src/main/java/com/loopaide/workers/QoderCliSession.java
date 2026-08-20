package com.loopaide.workers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class QoderCliSession implements PersistentSession {
  private static final Logger log = LoggerFactory.getLogger(QoderCliSession.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String EOF = "__EOF__";
  private static final String INIT_ID = "init-1";

  private final Process process;
  private final BufferedWriter writer;
  private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
  private final Thread readerThread;
  private final AtomicBoolean initialized = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);

  public QoderCliSession(List<String> argv, Path cwd) throws IOException {
    ProcessBuilder pb = new ProcessBuilder(argv);
    pb.directory(cwd.toFile());
    pb.redirectErrorStream(true);
    this.process = pb.start();
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    this.writer =
        new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
    this.readerThread = new Thread(() -> readLoop(reader), "qodercli-session-" + process.pid());
    this.readerThread.setDaemon(true);
    this.readerThread.start();
  }

  @Override
  public void send(String prompt) throws IOException {
    ensureInitialized();
    ObjectNode user = MAPPER.createObjectNode();
    user.put("type", "user");
    ObjectNode message = user.putObject("message");
    message.put("role", "user");
    ArrayNode content = message.putArray("content");
    ObjectNode textBlock = content.addObject();
    textBlock.put("type", "text");
    textBlock.put("text", prompt == null ? "" : prompt);
    writeLine(user.toString());
  }

  @Override
  public String nextLine() throws IOException {
    try {
      String line = lines.take();
      return EOF.equals(line) ? null : line;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  @Override
  public boolean isAlive() {
    return !closed.get() && process.isAlive() && readerThread.isAlive();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      readerThread.interrupt();
      process.destroyForcibly();
    }
  }

  private void ensureInitialized() throws IOException {
    if (initialized.compareAndSet(false, true)) {
      ObjectNode req = MAPPER.createObjectNode();
      req.put("type", "control_request");
      req.put("request_id", INIT_ID);
      ObjectNode request = req.putObject("request");
      request.put("type", "initialize");
      request.put("supportsCatalogReadyInitialize", true);
      request.put("initializeTimeoutMs", 30000);
      writeLine(req.toString());
      waitForInitializeResponse();
    }
  }

  private void waitForInitializeResponse() throws IOException {
    long deadline = System.currentTimeMillis() + 30000;
    while (System.currentTimeMillis() < deadline) {
      String line = null;
      try {
        line = lines.poll(100, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("initialize interrupted");
      }
      if (line == null) {
        continue;
      }
      if (EOF.equals(line)) {
        throw new IOException("qodercli session ended before initialize response");
      }
      if (isInitializeResponse(line)) {
        return;
      }
    }
    throw new IOException("qodercli initialize handshake timed out");
  }

  private boolean isInitializeResponse(String line) {
    return Json.object(line).filter(QoderCliSession::matchesInit).isPresent();
  }

  static boolean matchesInit(JsonNode node) {
    return "control_response".equals(node.path("type").asText(""))
        && "init-1".equals(nestedRequestId(node));
  }

  private static String nestedRequestId(JsonNode node) {
    String direct = Json.field(node, "request_id");
    if (direct != null && !direct.isBlank()) {
      return direct;
    }
    return Json.field(node.path("response"), "request_id");
  }

  private void writeLine(String text) throws IOException {
    writer.write(text);
    writer.write('\n');
    writer.flush();
  }

  private void readLoop(BufferedReader reader) {
    try {
      String line;
      while ((line = reader.readLine()) != null) {
        try {
          lines.put(line);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        }
      }
    } catch (IOException e) {
      if (!closed.get()) {
        log.warn("qodercli session reader error", e);
      }
    } finally {
      try {
        lines.put(EOF);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
