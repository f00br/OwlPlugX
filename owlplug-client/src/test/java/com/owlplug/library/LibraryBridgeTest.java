package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryBridgeTest {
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
