package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** No read API. Only a paired extension can append a bounded batch. */
final class Bridge implements AutoCloseable {
  static final String ORIGIN = "chrome-extension://nfmjalmbjckgkemihhlecelbbpnagnpo";
  private final Library db;
  private final Path paired;
  private final Runnable changed;
  final HttpServer server;

  Bridge(Library db, int port, Runnable changed) throws IOException {
    this.db = db;
    this.changed = changed;
    this.paired = db.root.resolveSibling("browser.sha256");
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
    server.createContext("/v1", this::receive);
    server.setExecutor(Executors.newFixedThreadPool(2, Thread.ofVirtual().factory()));
    server.start();
  }

  boolean paired() {
    return Files.isRegularFile(paired);
  }

  String pair() throws IOException {
    byte[] bytes = new byte[24];
    new SecureRandom().nextBytes(bytes);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    atomic(paired, digest(secret.getBytes(UTF_8)).getBytes(UTF_8));
    return secret;
  }

  void revoke() throws IOException {
    Files.deleteIfExists(paired);
  }

  public void close() {
    server.stop(0);
  }

  private void receive(HttpExchange ex) throws IOException {
    try (ex) {
      var h = ex.getRequestHeaders();
      String auth = h.getFirst("Authorization");
      if (!ORIGIN.equals(h.getFirst("Origin"))
          || !("127.0.0.1:" + server.getAddress().getPort()).equals(h.getFirst("Host"))
          || !"POST".equals(ex.getRequestMethod())
          || !"/v1".equals(ex.getRequestURI().toString())
          || auth == null
          || !auth.startsWith("Bearer ")
          || !paired()
          || !MessageDigest.isEqual(
              digest(auth.substring(7).getBytes(UTF_8)).getBytes(UTF_8),
              Files.readAllBytes(paired))) {
        ex.sendResponseHeaders(403, -1);
        return;
      }
      byte[] bytes = ex.getRequestBody().readNBytes(4_000_001);
      if (bytes.length > 4_000_000) {
        ex.sendResponseHeaders(413, -1);
        return;
      }
      byte[] response;
      try {
        response = JSON.writeValueAsBytes(handle(JSON.readTree(bytes)));
      } catch (IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
        ex.sendResponseHeaders(400, -1);
        return;
      } catch (Exception e) {
        ex.sendResponseHeaders(503, -1);
        return;
      }
      ex.getResponseHeaders().set("Content-Type", "application/json");
      ex.sendResponseHeaders(200, response.length);
      ex.getResponseBody().write(response);
    }
  }

  static String clean(JsonNode row, String key, int limit) {
    String value = row.path(key).asText("").strip();
    return value.substring(0, Math.min(limit, value.length()));
  }

  private synchronized Map<String, Object> handle(JsonNode request) throws IOException {
    String mode = request.path("mode").asText();
    if ("ping".equals(mode)) return Map.of("status", "ready");
    var items = request.path("items");
    String uid = UUID.fromString(request.path("id").asText()).toString();
    if (!items.isArray() || items.isEmpty() || items.size() > 3000)
      throw new IllegalArgumentException();
    List<String> urls = new ArrayList<>();
    for (var row : items) {
      String url = row.path("url").asText();
      if (key(url).isEmpty() || sensitive(url)) throw new IllegalArgumentException();
      urls.add(url);
    }
    if ("feed".equals(mode)) {
      db.change(
          d -> {
            for (var row : items) {
              var n = new News();
              n.title = clean(row, "title", 500);
              n.url = row.path("url").asText();
              n.source = "Vivaldi · Manual capture";
              d.feed.putIfAbsent(key(n.url), n);
            }
          });
      changed.run();
      return Map.of("id", uid, "status", "saved");
    }
    if (!"save".equals(mode)) throw new IllegalArgumentException();
    var b = db.preview("Vivaldi · " + urls.size(), urls);
    b.id = uid;
    for (int i = 0; i < b.rows.size(); i++) {
      var row = b.rows.get(i);
      var item = items.get(i);
      row.title = clean(item, "title", 500);
      row.quote = clean(item, "quote", 3000);
      String image = PublicPages.publicLink(item.path("image").asText(""));
      if (!image.isEmpty()) {
        try {
          PublicPages.safe(image);
          row.meta.put("pageImage", image);
        } catch (IOException ignored) {
          // An unsupported thumbnail must never block a valid page capture.
        }
      }
      row.note = clean(item, "note", 2000);
    }
    var saved = db.save(b);
    changed.run();
    return Map.of(
        "id",
        uid,
        "status",
        saved.rows.stream().anyMatch(r -> "saved".equals(r.state)) ? "saved" : "existing");
  }
}
