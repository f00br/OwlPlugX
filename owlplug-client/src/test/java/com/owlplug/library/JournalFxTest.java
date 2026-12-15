package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import com.owlplug.theme.OwlPlugDarkTheme;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import javafx.application.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named = "owlplugx.fx", matches = "true")
class JournalFxTest {
  @Test
  void browseWatchAndReopen(@TempDir Path root) throws Exception {
    try {
      Platform.startup(() -> {});
    } catch (IllegalStateException started) {
    }
    var task =
        new FutureTask<Void>(
            () -> {
              Application.setUserAgentStylesheet(new OwlPlugDarkTheme().getUserAgentStylesheet());
              var db = new Library(root);
              for (int i = 0; i < 3; i++) {
                var batch =
                    db.preview(
                        "Browser",
                        List.of(
                                "velvet-reverb",
                                "subway-synth",
                                "neon-samples",
                                "orbital-presets",
                                "reaper-scripts",
                                "fm1-firmware",
                                "cloud-synth",
                                "prism-delay")
                            .stream()
                            .map(x -> "https://example.org/" + x)
                            .toList());
                for (var r : batch.rows) {
                  r.raw += "/" + i;
                  r.title =
                      switch (batch.rows.indexOf(r)) {
                        case 0 -> "Velvet Reverb";
                        case 1 -> "Subway Synth";
                        case 2 -> "Neon Samples";
                        case 3 -> "Orbital Presets";
                        case 4 -> "REAPER Scripts";
                        case 5 -> "FM1 Firmware";
                        case 6 -> "Cloud Synth";
                        default -> "Prism Delay";
                      };
                }
                db.save(batch);
              }
              assertTrue(db.view().enrich);
              var ui = new LibraryPane(db, new Pane(), null);
              var scene = new Scene(ui, 1160, 650);
              scene.getStylesheets().add(getClass().getResource("/owlplug.css").toExternalForm());
              render(ui, "grid");
              assertEquals(24, ui.list.getItems().size());
              var first = ui.list.getItems().getFirst();
              var last = ui.list.getItems().getLast();
              var editor = ui.details.lookup("#toggle-watch");
              db.change(d -> d.cards.get(last.id).facts.put("cover", "Pending"));
              ui.artworkChanged(last.id);
              assertSame(editor, ui.details.lookup("#toggle-watch"));
              assertSame(first, ui.list.getSelectionModel().getSelectedItem());
              assertSame(db.view().cards.get(last.id), ui.list.getItems().getLast());
              ui.artworkChanged(first.id);
              assertEquals(first.id, ui.list.getSelectionModel().getSelectedItem().id);
              ui.tabs.getSelectionModel().select(3);
              render(ui, "watch");
              assertTrue(ui.list.getItems().isEmpty());
              assertEquals(3, ui.tabs.getSelectionModel().getSelectedIndex());
              ui.tabs.getSelectionModel().select(0);
              ui.category.setValue("Effects");
              assertEquals(6, ui.list.getItems().size());
              ui.search.setText("zzz");
              assertTrue(ui.list.getItems().isEmpty());
              ui.tabs.getSelectionModel().select(2);
              ui.tabs.getSelectionModel().select(0);
              assertEquals(24, ui.list.getItems().size());
              ((ToggleButton) ui.lookup("#journal-list-mode")).fire();
              render(ui, "list");
              assertFalse(ui.grid.isSelected());
              var id = ui.list.getItems().getFirst().id;
              ((Button) ui.details.lookup("#toggle-watch")).fire();
              assertTrue(db.view().cards.get(id).watch);
              ui.tabs.getSelectionModel().select(3);
              render(ui, "watching");
              assertEquals(1, ui.list.getItems().size());
              var category = (ComboBox<?>) ui.details.lookup("#edit-category");
              category.getSelectionModel().select(category.getItems().indexOf("Preset packs"));
              assertEquals("Preset packs", new Library(root).view().cards.get(id).category);
              ((Button) ui.details.lookup("#toggle-watch")).fire();
              assertTrue(ui.list.getItems().isEmpty());
              ui.tabs.getSelectionModel().select(0);
              assertEquals(24, ui.list.getItems().size());
              ui.grid.fire();
              ui.resize(800, 540);
              render(ui, "compact");
              assertFalse(new Library(root).view().cards.get(id).watch);
              ui.shutdown();
              return null;
            });
    Platform.runLater(task);
    task.get(35, TimeUnit.SECONDS);
  }

  static void render(LibraryPane ui, String name) throws Exception {
    ui.applyCss();
    ui.layout();
    var path = System.getProperty("owlplugx.snapshots");
    if (path != null)
      javax.imageio.ImageIO.write(
          javafx.embed.swing.SwingFXUtils.fromFXImage(ui.snapshot(null, null), null),
          "png",
          Path.of(path, name + ".png").toFile());
  }
}
