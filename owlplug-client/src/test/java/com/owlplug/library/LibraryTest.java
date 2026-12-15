package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryTest {
  @TempDir Path root;

  @Test
  void orderedCrashRecovery() throws Exception {
    Library db = new Library(root);
    var lines = new ArrayList<String>();
    for (int i = 0; i < 500; i++) lines.add("https://synth.example/Звук/" + i);
    lines.addAll(
        List.of(
            lines.getFirst(),
            "https://forum.example/topic#post-1",
            "https://forum.example/topic#post-2",
            "bad line",
            "",
            "https://x.example/?token=neverexport",
            "https://SYNTH.example/Звук/1?utm_source=feed"));
    var batch = db.preview("Workspace", lines);
    assertEquals("duplicate", batch.rows.get(500).state);
    db.stage(batch);
    assertEquals(0, db.view().cards.size());
    var resumed = new Library(root);
    assertEquals(502, resumed.view().cards.size());
    var report = resumed.view().batches.get(batch.id);
    assertEquals(507, report.rows.size());
    assertEquals("invalid", report.rows.get(503).state);
    assertEquals("private", report.rows.get(505).state);
    assertEquals(lines.subList(0, 505), Library.lines(report).lines().limit(505).toList());
    resumed.save(resumed.preview("repeat", lines));
    assertEquals(502, resumed.view().cards.size());
    resumed.undo(batch.id);
    assertEquals(502, resumed.view().cards.size());
    Path archive = root.resolve("backup.zip");
    resumed.archive(archive);
    var fresh = new Library(root.resolve("empty"));
    fresh.restore(archive);
    assertArrayEquals(resumed.portable(), fresh.portable());
    assertFalse(Files.readString(fresh.file).contains("neverexport"));
    byte[] broken = Files.readAllBytes(archive);
    broken[100] ^= 1;
    Files.write(archive, broken);
    assertThrows(Exception.class, () -> fresh.restore(archive));
    assertEquals(502, new Library(fresh.root).view().cards.size());
  }

  @Test
  void groupWithoutLosingHistory() {
    var d = new Library.Data();
    var a = new Library.Card();
    a.title = "Demo Voice v1.0";
    a.note = "Pad";
    var b = new Library.Card();
    b.title = "Demo Voice v2.0";
    d.cards.put(a.id, a);
    d.cards.put(b.id, b);
    assertEquals(List.of(b), Products.suggestions(d, a));
    Products.link(d, List.of(a.id, b.id));
    assertEquals(a.product, b.product);
    Products.separate(d, b.id);
    Products.ignore(d, a.id, b.id);
    assertTrue(Products.suggestions(d, a).isEmpty());
    assertEquals("Pad", a.note);
    assertEquals(2, d.cards.size());
  }

  @Test
  void preserveLaterChanges() throws Exception {
    Library db = new Library(root);
    var batch = db.save(db.preview("tabs", List.of("https://one.example", "https://two.example")));
    var saved = db.save(batch);
    assertEquals(batch.id, saved.id);
    db.change(
        d -> {
          var c = d.cards.get(saved.rows.getFirst().card);
          c.edited = true;
          c.note = "Голос";
        });
    db.undo(batch.id);
    assertEquals(1, db.view().cards.size());
    assertTrue(db.view().cards.values().iterator().next().searchable().contains("голос"));
    assertEquals(List.of("https://a.example"), Library.parse("<a href='https://a.example'>A</a>"));
    assertEquals(List.of("https://b.example"), Library.parse("{\"urls\":[\"https://b.example\"]}"));
    assertTrue(Library.key("file:///a").isEmpty());
  }
}
