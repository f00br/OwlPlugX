package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryManualTest {
  @Test
  void carryDocumentsAndMigrate(@TempDir Path root) throws Exception {
    var db = new Library(root.resolve("original"));
    Files.writeString(db.file, "{\"schema\":1,\"cards\":{}}");
    var upgraded = new Library(db.root);
    assertEquals(2, upgraded.view().schema);
    var c = new Library.Card();
    upgraded.change(d -> d.cards.put(c.id, c));
    var doc = Files.writeString(root.resolve("example.md"), "## Sidechain\nDetector input");
    upgraded.attach(c.id, doc, "Example Labs", "1.0", "en");
    Path zip = root.resolve("full.zip");
    upgraded.archive(zip);
    var other = new Library(root.resolve("fresh"));
    other.restore(zip);
    assertArrayEquals(upgraded.portable(), other.portable());
    var manual = other.view().cards.get(c.id).manuals.getFirst();
    assertEquals(
        Files.readString(doc),
        Files.readString(other.root.resolve("documents").resolve(manual.sha256())));
  }
}
