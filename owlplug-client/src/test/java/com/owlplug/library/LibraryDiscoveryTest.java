package com.owlplug.library;

import static com.owlplug.library.PublicPages.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryDiscoveryTest {
  Page page(int code, String body) {
    return new Page(
        "https://audio.example/news",
        code,
        "application/rss+xml",
        body.getBytes(),
        "",
        "",
        "",
        900);
  }

  @Test
  void noNetworkOrDenied(@TempDir Path dir) throws Exception {
    var db = new Library(dir);
    var batch =
        db.save(db.preview("Offline", List.of("https://offline.example", "https://music.example")));
    for (int code : List.of(403, 404, 429, 503)) {
      var e = assertThrows(IOException.class, () -> page(code, "").document());
      assertEquals("HTTP " + code, Discovery.error(e));
    }
    assertEquals(90, retry("90"));
    assertEquals(2, new Library(dir).view().cards.size());
    assertEquals("saved", batch.state);
    for (String url :
        List.of(
            "http://localhost",
            "http://127.0.0.1",
            "http://10.0.0.1",
            "file:///temp",
            "https://feed.example/?access_token=x",
            "https://feed.example/a.exe",
            "http://[::1]")) assertThrows(IOException.class, () -> safe(url));
    assertThrows(IOException.class, () -> new PublicDns().resolve("127.0.0.1"));
  }

  @Test
  void keepStatesAndAnchors() throws Exception {
    var doc =
        page(
                200,
                "<rss><channel><item><title>Granular voice"
                    + " pad</title><link>https://forum.example/t#post-3</link></item></channel></rss>")
            .document();
    var items = articles(doc, "");
    assertEquals(1, items.size());
    assertTrue(items.getFirst().url.endsWith("#post-3"));
    var data = new Library.Data();
    Discovery.merge(data, items);
    items.getFirst().read = true;
    Discovery.merge(data, articles(doc, ""));
    assertTrue(data.feed.values().iterator().next().read);
    assertTrue(data.cards.isEmpty());
    var c = new Library.Card();
    c.title = items.getFirst().title;
    c.tags = Catalog.tags(c.title);
    assertTrue(Catalog.matches(c, "что я сохранял для превращения голоса в гранулярный пэд"));
    assertFalse(Catalog.matches(c, "пэд/123"));
    var blank = new Library.Card();
    blank.title = "Guitar amp";
    var model = new TaskSearch(List.of(c, blank));
    var vector = TaskSearch.vector("Превратить голос в гранулярный пэд");
    assertTrue(model.score(vector, c.id).score() > .7);
    assertEquals(0, model.score(vector, blank.id).score());
    assertEquals(
        "https://github.com/example/synth/releases.atom", Discovery.address("example/synth"));
  }
}
