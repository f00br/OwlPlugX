package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.owlplug.plugin.model.Plugin;
import com.owlplug.plugin.model.PluginComponent;
import com.owlplug.plugin.model.PluginFormat;
import com.owlplug.plugin.model.PluginType;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryCatalogTest {
  private static Library.Card classify(String title, String url) {
    Library.Card card = new Library.Card();
    card.url = url;
    card.title = title;
    Catalog.classify(card);
    return card;
  }

  @Test
  void usesContentAcrossHostsWithoutWorkspaceOrNetwork() {
    assertEquals("Effects", classify("", "https://shop.example/vst/echo-delay").category);
    assertEquals("Synths", classify("Wavetable synthesizer", "").category);
    assertEquals("Sample libraries", classify("Felt piano for Kontakt", "").category);
    assertEquals("Preset packs", classify("Synth presets for Serum", "").category);
    assertEquals("FM1 firmware", classify("Firmware 2.0", "https://example.org/FM-1").category);
    assertEquals("REAPER tools", classify("", "https://github.com/example/ReaScripts").category);
    assertEquals("REAPER tools", classify("Mix tool for REAPER", "").category);
    assertEquals("Software", classify("Stand-alone audio editor", "").category);
    assertEquals(
        "Other", classify("Studio reference", "https://example.org/?q=compressor").category);
    assertEquals("Other", classify("FM10 firmware", "").category);
    assertEquals("Other", classify("Image presets", "").category);
  }

  @Test
  void richerMetadataRefinesAutomaticHintsButManualSelectionSurvives(@TempDir Path path)
      throws Exception {
    Library db = new Library(path);
    var batch = db.save(db.preview("Any workspace", List.of("https://vendor.example/unknown")));
    String id = batch.rows.getFirst().card;
    assertEquals("Other", db.view().cards.get(id).category);
    db.change(
        data -> {
          var card = data.cards.get(id);
          card.description = "A virtual instrument with 500 presets and delay effects.";
          Catalog.classify(card);
          assertEquals("Synths", card.category);
          Catalog.setCategory(card, "Custom collection");
        });
    var afterRestart = new Library(path);
    afterRestart.undo(batch.id);
    var card = afterRestart.view().cards.get(id);
    assertTrue(Catalog.manual(card));
    card.title = "Classic compressor";
    Catalog.classify(card);
    assertFalse(Catalog.reclassify(card));
    assertEquals("Custom collection", card.category);
    assertThrows(IllegalArgumentException.class, () -> Catalog.setCategory(card, "x".repeat(65)));
    Catalog.setCategory(card, null);
    assertFalse(Catalog.manual(card));
    assertEquals("Effects", card.category);
  }

  @Test
  void storedPluginTypeBeatsNameGuessWithoutScanningAnyFiles() {
    var data = new Library.Data();
    var instrument = new Plugin();
    instrument.setName("Echo Delay");
    instrument.setManufacturerName("Example");
    instrument.setUid("1");
    instrument.setFormat(PluginFormat.VST3);
    instrument.setType(PluginType.INSTRUMENT);
    instrument.setScanComplete(true);
    var shell = new Plugin();
    shell.setScanComplete(true);
    var effect = new PluginComponent();
    effect.setName("Synth color");
    effect.setManufacturerName("Example");
    effect.setUid("2");
    effect.setPluginFormat(PluginFormat.VST3);
    effect.setType(PluginType.EFFECT);
    shell.getComponents().add(effect);

    var snapshot = Installed.snapshot(List.of(instrument, shell));
    Installed.sync(data, snapshot, true);
    assertEquals(
        List.of("Synths", "Effects"), data.cards.values().stream().map(c -> c.category).toList());
    var card = data.cards.values().iterator().next();
    Catalog.setCategory(card, "Live sound");
    Installed.sync(data, snapshot, false);
    assertEquals("Live sound", card.category);
    Catalog.setCategory(card, "");
    assertEquals("Synths", card.category);
  }

  @Test
  void markdownTitleDrivesCategoryWithoutChangingTags() {
    var data = new Library.Data();
    var row = new Library.Row();
    row.title = "Atmospheric Serum presets.md";
    row.meta.put("tags", "мои теги");
    row.key = "test";
    Notes.apply(data, row);
    Library.Card card = data.cards.get(row.card);
    assertEquals("Preset packs", card.category);
    assertEquals("мои теги", card.tags);
    assertEquals("Markdown", card.facts.get("sourceType"));
  }

  @Test
  void upgradesOldGeneratedLabelsExactlyOnceWhilePreservingUserData() {
    var card = new Library.Card();
    card.title = "Vocal reverb";
    card.note = "Моя заметка";
    card.category = "Страница";
    card.tags = "голос вокал vocal voice речь · реверберация пространство reverb";
    card.facts.put("titleOrigin", "Заголовок страницы");
    assertTrue(Catalog.reclassify(card));
    assertFalse(Catalog.reclassify(card));
    assertEquals("Effects", card.category);
    assertEquals("Vocals · Reverb", card.tags);
    assertEquals("Моя заметка", card.note);
    assertEquals("Page title", card.facts.get("titleOrigin"));
    assertTrue(Catalog.matches(card, "голос реверб"));
    var search = new TaskSearch(List.of(card));
    assertEquals("Reverb", search.score(TaskSearch.vector("реверб"), card.id).reason());

    var custom = new Library.Card();
    custom.category = "Live";
    custom.tags = "мой сет";
    custom.title = "Wavetable synth";
    assertTrue(Catalog.reclassify(custom));
    assertEquals("Live", custom.category);
    assertTrue(Catalog.manual(custom));
    assertEquals("мой сет", custom.tags);
  }
}
