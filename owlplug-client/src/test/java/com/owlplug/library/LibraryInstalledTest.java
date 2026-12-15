package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class LibraryInstalledTest {
  @Test
  void relinkWithoutDestructiveRescan() {
    var d = new Library.Data();
    var card = new Library.Card();
    card.note = "Voice";
    card.url = "https://audio.example/one";
    d.cards.put(card.id, card);
    var a = Installed.identity("Example", "Lab", "VST3", "17", "", "1.1", true);
    var b = Installed.identity("Companion", "Lab", "VST3", "19", "", "1.1", true);
    var c = Installed.identity("Example", "Lab", "VST", "", "", "", true);
    var plugins = List.of(a, b, c);
    Installed.link(d, card.id, a, plugins);
    Installed.sync(d, plugins, true);
    assertEquals(2, d.cards.size());
    assertEquals("VST3 1.1", card.installed);
    Installed.sync(d, List.of(), false);
    assertEquals("", card.installed);
    assertEquals("Voice", card.note);
    Installed.sync(d, plugins, false);
    assertEquals("VST3 1.1", card.installed);
    assertEquals(2, d.cards.size());
  }
}
