package com.owlplug.library;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryCoversTest {
  private static final String PAGE = "https://music.example/posts/1";
  private static final String IMAGE = "https://music.example/products/blue.webp";
  // Locally generated solid blue 96x64 WebP.
  private static final byte[] BLUE =
      Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4TBUAAAAvX8APAAcQ0f/+B4CE8H++FNH/1B8A");

  private static PublicPages.Page html(String html) {
    return new PublicPages.Page(PAGE, 200, "text/html", html.getBytes(UTF_8), "", "", "", 0);
  }

  private static PublicPages.Page image() {
    return new PublicPages.Page(IMAGE, 200, "image/webp", BLUE, "", "", "", 0);
  }

  @Test
  void lazyArtworkWinsAndPrivateOrGenericImagesStayOut() throws IOException {
    var doc =
        html("""
      <title>Blue Synth</title>
      <meta property="og:image" content="/theme/logo.png">
      <article>
        <section class="descr">
          <div class="download"><img src="/wrong.jpg"></div>
          <img itemprop="image" data-src="/products/blue.webp" src="/loading.gif">
        </section>
      </article>
      """)
            .document();
    assertEquals(List.of(IMAGE), Covers.candidates(doc, "https://localhost/image.jpg"));
    for (String url :
        List.of(
            "file:///read.jpg",
            "http://127.0.0.1/cache.png",
            "https://music.example/track.jpg?token=abc",
            "https://box.local/cache.png",
            "https://music.example/pixel.gif",
            "https://music.example/payload.exe")) assertEquals("", Covers.candidate(url));
  }

  @Test
  void graphAndRelativeMetadataUseBoundedDistinctFallbacks() throws IOException {
    var page =
        html(
            """
      <title>Blue Synth</title>
      <meta property="og:image" content="//cdn.example/preview.png">
      <meta name="twitter:image" content="preview.jpg">
      <meta name="twitter:image:src" content="/extra.jpg">
      <script type="application/ld+json">not JSON</script>
      <script type="application/ld+json">
        {"@graph":[{"@type":"Product","image":[{"url":"/products/blue.webp"}]}]}
      </script>
      """);
    var card = new Library.Card();
    card.url = PAGE;
    card.facts.put("pageImage", IMAGE);
    assertEquals(
        List.of(
            IMAGE, "https://cdn.example/preview.png", "https://music.example/posts/preview.jpg"),
        PublicPages.metadata(card, page));
    assertEquals(IMAGE, card.image);
  }

  private static byte[] png(int width, int height) throws IOException {
    var stream = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", stream);
    return stream.toByteArray();
  }

  private static BufferedImage decode(String cover) throws IOException {
    assertTrue(cover.length() < 150000);
    return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(cover)));
  }

  @Test
  void thumbnailKeepsShapeAndRejectsInvalidImages() throws IOException {
    var thumb = decode(Covers.thumbnail(png(1800, 900)));
    assertEquals(384, thumb.getWidth());
    assertEquals(192, thumb.getHeight());
    assertEquals(96, decode(Covers.thumbnail(BLUE)).getWidth());
    assertThrows(IOException.class, () -> Covers.thumbnail(png(1, 1)));
    assertThrows(IOException.class, () -> Covers.thumbnail(new byte[3_000_001]));
    assertThrows(IOException.class, () -> Covers.thumbnail("<html>".getBytes(UTF_8)));
  }

  @Test
  void editDuringEnrichmentSurvivesAndImagePersists(@TempDir Path dir) throws IOException {
    var db = new Library(dir);
    var batch = db.save(db.preview("Test", List.of(PAGE)));
    String id = batch.rows.getFirst().card;
    var visited = new ArrayList<String>();
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, picture) -> {
              visited.add(url);
              if (!picture)
                return html(
                    """
          <title>Audio effect</title>
          <meta property="og:image" content="/missing.jpg">
          <meta name="twitter:image" content="/products/blue.webp">
          """);
              if (url.endsWith("missing.jpg")) throw new IOException("HTTP 404");
              db.change(
                  d -> {
                    var card = d.cards.get(id);
                    card.title = "My title";
                    card.note = "Keep me";
                    card.watch = true;
                    Catalog.setCategory(card, "My edits");
                  });
              return image();
            })) {
      worker.processNext();
    }
    var card = new Library(dir).view().cards.get(id);
    assertEquals(List.of(PAGE, "https://music.example/missing.jpg", IMAGE), visited);
    assertEquals("OK", card.fetch);
    assertEquals("My title", card.title);
    assertEquals("Keep me", card.note);
    assertEquals("My edits", card.category);
    assertTrue(card.watch);
    assertEquals(IMAGE, card.image);
    assertEquals(64, decode(card.cover).getHeight());
  }

  @Test
  void coverRetryOnlyVisitsEligiblePublicCardsAndCanBeCancelled(@TempDir Path dir)
      throws IOException {
    var db = new Library(dir);
    var batch = db.save(db.preview("Fixture", List.of(PAGE, PAGE + "1", PAGE + "2", PAGE + "3")));
    String id = batch.rows.getFirst().card;
    db.change(
        d -> {
          var card = d.cards.get(id);
          card.fetch = "OK";
          card.title = "Keep this";
          card.edited = true;
          d.cards.get(batch.rows.get(1).card).fetch = "offline";
          d.cards.get(batch.rows.get(2).card).fetch = "HTTP 404";
          var done = d.cards.get(batch.rows.get(3).card);
          done.fetch = "OK";
          done.cover = "existing";
          Discovery.queueCovers(d);
        });
    var visited = new ArrayList<String>();
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, picture) -> {
              visited.add(url);
              return picture
                  ? image()
                  : html(
                      "<title>Changed</title><meta property='og:image'"
                          + " content='/products/blue.webp'>");
            })) {
      db.change(Discovery::cancelCovers);
      worker.processNext();
      assertTrue(visited.isEmpty());
      db.change(Discovery::queueCovers);
      worker.processNext();
      worker.processNext();
    }
    assertFalse(db.view().enrich);
    assertEquals(List.of(PAGE, IMAGE), visited);
    var result = db.view().cards.get(id);
    assertEquals("Keep this", result.title);
    assertEquals("OK", result.fetch);
    assertFalse(result.cover.isBlank());
    assertFalse(result.facts.containsKey("cover"));
  }

  @Test
  void browserArtworkSurvivesMissingPage(@TempDir Path dir) throws IOException {
    var db = new Library(dir);
    var batch = db.preview("Browser", List.of(PAGE));
    batch.rows.getFirst().meta.put("pageImage", IMAGE);
    String id = db.save(batch).rows.getFirst().card;
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, picture) -> {
              if (!picture) throw new IOException("HTTP 404");
              assertEquals(IMAGE, url);
              return image();
            })) {
      worker.processNext();
    }
    var card = db.view().cards.get(id);
    assertEquals("HTTP 404", card.fetch);
    assertEquals(IMAGE, card.image);
    assertFalse(card.cover.isBlank());
  }

  @Test
  void scheduledHostPauseSurvivesRestartAndOtherSitesContinue(@TempDir Path dir)
      throws IOException {
    String paused = "https://paused.example/post";
    String ready = "https://available.example/post";
    var db = new Library(dir);
    db.save(db.preview("Public", List.of(paused, ready, "http://127.0.0.1/post")));
    long due = System.currentTimeMillis() + 900000L;
    db.change(
        d -> {
          d.cards.values().forEach(card -> card.fetch = "OK");
          Discovery.queueCovers(d, "paused.example", due);
          assertEquals(
              1,
              d.cards.values().stream()
                  .filter(c -> "Pending".equals(c.facts.get("cover")))
                  .count());
          Discovery.queueCovers(d);
        });
    var reopened = new Library(dir);
    assertEquals(due, reopened.view().sourceCooldowns.get("paused.example"));
    var visited = new ArrayList<String>();
    try (var worker =
        new Discovery(
            reopened,
            msg -> {},
            (url, picture) -> {
              visited.add(url);
              return html("<title>Ready</title>");
            })) {
      worker.processNext();
      worker.processNext();
      worker.processNext();
    }
    assertEquals(List.of(ready), visited);
    assertTrue(reopened.view().enrich);
    assertEquals(due, PublicPages.resumeAt(paused));
  }

  @Test
  void throttledPageAndImageStayBoundedAcrossRuns(@TempDir Path dir) throws IOException {
    for (int status : List.of(429, 503)) {
      boolean pictureFailure = status == 503;
      String host = "slow" + status + ".example";
      String page = "https://" + host + "/first";
      var db = new Library(dir.resolve(host));
      var batch = db.save(db.preview("Public", List.of(page, page + "-2")));
      String id = batch.rows.getFirst().card;
      db.change(
          d -> {
            if (pictureFailure) {
              d.cards.values().forEach(c -> c.fetch = "OK");
              Discovery.queueCovers(d);
            }
            d.enrich = true;
          });
      var visited = new ArrayList<String>();
      try (var worker =
          new Discovery(
              db,
              msg -> {},
              (url, picture) -> {
                visited.add(url);
                if (pictureFailure && !picture)
                  return html(
                      "<title>Slow</title><meta property='og:image' content='" + page + ".jpg'>");
                var response =
                    new PublicPages.Page(url, status, "text/html", new byte[0], "", "", "", 900);
                PublicPages.respectRetry(host, response);
                return response;
              })) {
        worker.processNext();
        worker.processNext();
      }
      var reopened = new Library(dir.resolve(host));
      assertTrue(reopened.view().sourceCooldowns.get(host) > System.currentTimeMillis());
      var failed = reopened.view().cards.get(id);
      assertEquals(pictureFailure ? "OK" : "HTTP 429", failed.fetch);
      assertTrue(failed.facts.get("cover").contains("HTTP " + status));
      try (var worker =
          new Discovery(
              reopened,
              msg -> {},
              (url, picture) -> {
                throw new AssertionError();
              })) {
        worker.processNext();
      }
      assertEquals(pictureFailure ? List.of(page, page + ".jpg") : List.of(page), visited);
    }
  }

  @Test
  void temporaryOutageRetriesSameLinkAfterRestart(@TempDir Path dir) throws Exception {
    var db = new Library(dir);
    var batch = db.save(db.preview("Browser", List.of(PAGE)));
    var id = batch.rows.getFirst().card;
    var calls = new ArrayList<String>();
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, img) -> {
              calls.add(url);
              throw new IOException("HTTP 503");
            })) {
      worker.processNext();
      worker.processNext();
    }
    assertEquals(List.of(PAGE), calls);
    var reopened = new Library(dir);
    var waiting = reopened.view().cards.get(id);
    assertEquals(1, waiting.retries);
    assertTrue(waiting.retryAt > System.currentTimeMillis());
    assertTrue(Discovery.queued(waiting));
    try (var worker =
        new Discovery(
            reopened,
            msg -> {},
            (url, img) -> {
              calls.add(url);
              if (img) return image();
              return html(
                  "<title>Blue Synth</title><article><div class='descr'><img"
                      + " data-src='/products/blue.webp'></div></article>");
            })) {
      worker.processNext();
      assertEquals(1, calls.size());
      reopened.change(d -> d.cards.get(id).retryAt = 1);
      worker.processNext();
    }
    assertEquals(List.of(PAGE, PAGE, IMAGE), calls);
    var done = new Library(dir).view().cards.get(id);
    assertEquals("OK", done.fetch);
    assertFalse(done.artwork().isBlank());
    assertFalse(Discovery.queued(done));
    assertEquals(0, done.retries);
  }

  @Test
  void userImageWinsOverLateResponseAndCanBeUndone(@TempDir Path dir) throws Exception {
    var db = new Library(dir);
    var id = db.save(db.preview("Browser", List.of(PAGE))).rows.getFirst().card;
    String direct = "https://cdn.example/manual.png";
    String custom;
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, img) -> {
              if (!img)
                return html(
                    "<title>Echo</title><meta property='og:image' content='/products/blue.webp'>");
              if (url.equals(direct))
                return new PublicPages.Page(direct, 200, "image/png", png(150, 85), "", "", "", 0);
              assertEquals(IMAGE, url);
              return image();
            })) {
      assertThrows(IOException.class, () -> worker.customImage("http://localhost:1234/secret.png"));
      assertThrows(IOException.class, () -> worker.customImage(direct + "?token=abc"));
      custom = worker.customImage(direct);
      db.change(d -> Discovery.override(d.cards.get(id), custom, direct));
      worker.processNext();
    }
    var fresh = new Library(dir);
    var card = fresh.view().cards.get(id);
    assertEquals(custom, card.artwork());
    assertEquals(direct, card.customImage);
    assertFalse(card.cover.isBlank());
    assertNotEquals(card.cover, custom);
    fresh.change(d -> Discovery.override(d.cards.get(id), "", ""));
    assertEquals(card.cover, new Library(dir).view().cards.get(id).artwork());
  }

  @Test
  void browserCanSupplyAnImageOnSecondSave(@TempDir Path dir) throws Exception {
    var db = new Library(dir);
    var id = db.save(db.preview("Browser", List.of(PAGE))).rows.getFirst().card;
    db.change(
        d -> {
          d.cards.get(id).fetch = "OK";
          d.enrich = false;
        });
    var batch = db.preview("Browser", List.of(PAGE));
    batch.rows.getFirst().meta.put("pageImage", IMAGE);
    assertEquals(id, db.save(batch).rows.getFirst().card);
    assertEquals(1, db.view().cards.size());
    assertTrue(db.view().enrich);
    try (var worker =
        new Discovery(
            db,
            msg -> {},
            (url, img) -> {
              if (!img) throw new IOException("HTTP 503");
              assertEquals(IMAGE, url);
              return image();
            })) {
      worker.processNext();
    }
    var result = new Library(dir).view().cards.get(id);
    assertFalse(result.artwork().isBlank());
    assertEquals(IMAGE, result.image);
  }
}
