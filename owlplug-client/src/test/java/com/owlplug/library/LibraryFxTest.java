package com.owlplug.library;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.stream.*;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named = "owlplugx.fx", matches = "true")
class LibraryFxTest {
  @Test
  void importThenReopen(@TempDir Path root) throws Exception {
    try {
      Platform.startup(() -> {});
    } catch (IllegalStateException alreadyRunning) {
    }
    var task =
        new FutureTask<Void>(
            () -> {
              var pane = new LibraryPane(new Library(root), new Pane(), null);
              var scene = new Scene(pane, 1080, 680);
              pane.tabs.getSelectionModel().select(1);
              pane.applyCss();
              pane.layout();
              pane.input.setText(
                  IntStream.range(0, 500)
                      .mapToObj(i -> "https://music.example/Пэд/" + i)
                      .collect(Collectors.joining("\n")));
              assertEquals(500, pane.preview.getItems().size());
              ((Button) scene.lookup("#library-save")).fire();
              assertEquals(500, pane.list.getItems().size());
              var reopened = new LibraryPane(new Library(root), new Pane(), null);
              assertEquals(500, reopened.list.getItems().size());
              reopened.search.setText("пэд/487");
              assertEquals(1, reopened.list.getItems().size());
              return null;
            });
    Platform.runLater(task);
    task.get(30, TimeUnit.SECONDS);
  }
}
