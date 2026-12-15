package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryBridgeTest {
  @Test
  void captureArtworkAndManualPosts(@TempDir Path root) throws Exception {
    Library db = new Library(root.resolve("library"));
    try (Bridge bridge = new Bridge(db, 0, () -> {})) {
      var uri = URI.create("http://127.0.0.1:" + bridge.server.getAddress().getPort() + "/v1");
      var client = HttpClient.newHttpClient();
      var req =
          HttpRequest.newBuilder(uri)
              .header("Origin", Bridge.ORIGIN)
              .header("Authorization", "Bearer " + bridge.pair());
      var body = HttpResponse.BodyHandlers.ofString();
      var save =
          req.POST(
                  HttpRequest.BodyPublishers.ofString(
                      """
        {"id":"00000000-1111-2222-3333-444444444445","mode":"save","items":[
          {"url":"https://vendor.example/a","image":"https://cdn.example/a.png"},
          {"url":"https://vendor.example/b","image":"http://127.0.0.1/b.png"},
          {"url":"https://vendor.example/c","image":"https://cdn.example/c.jpg?token=invalid"}
        ]}
        """))
              .build();
      assertEquals(200, client.send(save, body).statusCode());
      var cards = db.view().cards.values().stream().toList();
      assertEquals(3, cards.size());
      assertEquals("https://cdn.example/a.png", cards.get(0).facts.get("pageImage"));
      assertFalse(cards.get(1).facts.containsKey("pageImage"));
      assertFalse(cards.get(2).facts.containsKey("pageImage"));
      var post =
          req.POST(
                  HttpRequest.BodyPublishers.ofString(
                      """
        {"id":"00000000-1111-2222-3333-444444444446","mode":"feed","items":[
          {"url":"https://forum.example/discussion","title":"New instruments"}
        ]}
        """))
              .build();
      assertEquals(200, client.send(post, body).statusCode());
      assertEquals(200, client.send(post, body).statusCode());
      assertEquals(1, db.view().feed.size());
      assertEquals("Vivaldi · Manual capture", db.view().feed.values().iterator().next().source);
    }
  }

  @Test
  void replayAndRevocation(@TempDir Path root) throws Exception {
    Library db = new Library(root.resolve("library"));
    try (Bridge bridge = new Bridge(db, 0, () -> {})) {
      var uri = URI.create("http://127.0.0.1:" + bridge.server.getAddress().getPort() + "/v1");
      var client = HttpClient.newHttpClient();
      var req =
          HttpRequest.newBuilder(uri)
              .header("Authorization", "Bearer " + bridge.pair())
              .POST(
                  HttpRequest.BodyPublishers.ofString(
                      """
          {"id":"00000000-1111-2222-3333-444444444444","mode":"save","items":[{"url":"https://forum.example/#post-2","quote":"voice"}]}
          """));
      var body = HttpResponse.BodyHandlers.ofString();
      assertEquals(403, client.send(req.build(), body).statusCode());
      req.header("Origin", Bridge.ORIGIN);
      assertEquals(200, client.send(req.build(), body).statusCode());
      assertEquals(200, client.send(req.build(), body).statusCode());
      assertEquals(1, db.view().batches.size());
      assertEquals("voice", db.view().cards.values().iterator().next().quote);
      bridge.revoke();
      assertEquals(403, client.send(req.build(), body).statusCode());
    }
  }
}
