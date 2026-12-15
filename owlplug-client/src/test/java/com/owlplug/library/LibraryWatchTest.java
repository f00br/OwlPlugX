package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LibraryWatchTest {
  @Test
  void compareOnlyOneListing() {
    var c = new Library.Card();
    var item = new Library.Card();
    c.url = item.url = "https://shop.example/synth";
    c.rules.prices = true;
    c.rules.threshold = "75";
    c.rules.currency = "USD";
    item.facts.put("product", "Synth Pro");
    item.facts.put("currency", "USD");
    item.facts.put("price", "99");
    Watch.observe(c, item);
    item.facts.put("price", "72");
    Watch.observe(c, item);
    Watch.observe(c, item);
    assertEquals(1, c.history.size());
    item.facts.put("price", "65");
    item.facts.put("currency", "EUR");
    Watch.observe(c, item);
    assertEquals(1, c.history.size());
    c.rules.revision = "rev B";
    item.title = "Firmware rev A";
    Watch.observe(c, item);
    assertEquals(3, c.rules.observations.size());
    assertTrue(c.facts.get("watch").contains("revision"));
  }
}
