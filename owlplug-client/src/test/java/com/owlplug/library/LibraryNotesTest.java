package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryNotesTest {
  @Test
  void selectedNotesOnly(@TempDir Path dir) throws Exception {
    var db = new Library(dir.resolve("data"));
    Path file = dir.resolve("Synth.md");
    String body =
        "---\ntags: [ambient]\n---\n#sound [[Patch]] ![[../sample.wav]] https://example.org/synth";
    Files.writeString(file, body);
    var draft = Notes.preview(db, List.of(file));
    assertEquals(2, draft.rows.size());
    assertTrue(db.view().cards.isEmpty());
    assertTrue(draft.rows.getFirst().meta.get("wiki").contains("../sample.wav"));
    var saved = db.save(draft);
    assertEquals(body, db.view().cards.get(saved.rows.getFirst().card).note);
    db.save(Notes.preview(db, List.of(file)));
    assertEquals(2, db.view().cards.size());
    db.undo(draft.id);
    assertEquals(2, db.view().cards.size());
    assertEquals(body, Files.readString(file));
  }
}
