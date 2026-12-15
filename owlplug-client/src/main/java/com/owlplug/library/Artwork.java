package com.owlplug.library;

import java.util.*;
import javafx.geometry.*;
import javafx.scene.canvas.Canvas;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.*;
import javafx.scene.shape.Rectangle;
import org.kordamp.ikonli.javafx.FontIcon;

/** Artwork stays local. When a page has no image, draw a distinct waveform from the entry ID. */
final class Artwork {
  private static final List<String> PALETTE =
      List.of(
          "#f79c6d", "#ad9fff", "#66daca", "#f3bd68", "#9fd2fa", "#91d886", "#82b4fa", "#bdc2d0");
  private static final List<String> SYMBOLS =
      List.of("tune", "piano", "waveform", "album", "chip", "code-tags", "apps", "folder-outline");

  static String tint(String category) {
    return PALETTE.get(Math.floorMod(Catalog.CATEGORIES.indexOf(category), PALETTE.size()));
  }

  static FontIcon icon(String symbol, int size) {
    var icon = new FontIcon("mdi2" + symbol.charAt(0) + "-" + symbol);
    icon.setIconSize(size);
    return icon;
  }

  static FontIcon symbol(String category, int size) {
    var icon =
        icon(
            SYMBOLS.get(Math.floorMod(Catalog.CATEGORIES.indexOf(category), SYMBOLS.size())), size);
    icon.setIconColor(Color.web(tint(category)));
    return icon;
  }

  static StackPane frame(Library.Card c, double width, double height) {
    var box = new StackPane();
    box.setMinSize(0, height);
    box.setPrefSize(width, height);
    box.setMaxHeight(height);
    box.setStyle("-fx-background-color:#0c0e13;");
    var clip = new Rectangle(width, height);
    clip.widthProperty().bind(box.widthProperty());
    clip.setArcHeight(12);
    clip.setArcWidth(12);
    box.setClip(clip);
    if (!c.artwork().isBlank()) {
      var img = Covers.image(c.artwork(), 384);
      if (img.getImage() != null && !img.getImage().isError()) {
        img.fitWidthProperty().bind(box.widthProperty());
        img.setFitHeight(height);
        box.getChildren().add(img);
        return box;
      }
    }
    var canvas = new Canvas();
    canvas.setManaged(false);
    canvas.setHeight(height);
    canvas.widthProperty().bind(box.widthProperty());
    canvas.widthProperty().addListener((o, a, b) -> draw(canvas, c));
    box.getChildren().add(canvas);
    var icon = symbol(c.category, height < 60 ? 18 : 24);
    if (height >= 60) {
      StackPane.setAlignment(icon, Pos.TOP_LEFT);
      StackPane.setMargin(icon, new Insets(12));
    }
    box.getChildren().add(icon);
    return box;
  }

  private static void draw(Canvas canvas, Library.Card c) {
    double w = canvas.getWidth(), h = canvas.getHeight();
    if (w < 1) return;
    var g = canvas.getGraphicsContext2D();
    var color = Color.web(tint(c.category));
    int seed = c.id.hashCode();
    var base = Color.web("#10121c");
    g.setFill(
        new LinearGradient(
            0,
            0,
            1,
            1,
            true,
            CycleMethod.NO_CYCLE,
            new Stop(0, base.interpolate(color, .12)),
            new Stop(.6, base.interpolate(color, .27)),
            new Stop(1, base)));
    g.fillRect(0, 0, w, h);
    var tone = color.deriveColor((seed % 21) * 1.1, 1, 1, 1);
    double phase = (seed % 127) / 20.0;
    int lines = h < 60 ? 12 : 32;
    g.setLineWidth(.84);
    for (int i = 0; i < lines; i++) {
      double t = (double) i / lines;
      g.setStroke(
          color.interpolate(tone, t).deriveColor(0, 1, 1, (h < 60 ? .3 : .85) * (1 - t * .83)));
      g.beginPath();
      for (int k = 0; k <= 110; k++) {
        double x = k / 110.;
        double wave =
            Math.sin(x * (6 + (seed & 7)) + phase + 2.7 * t) * .27
                + Math.sin(x * 19 + phase - 2 * t) * .06;
        double y = h * (.52 + t * .33 + wave * Math.sin(x * 2.8 + .25) - .12 * x);
        if (k == 0) g.moveTo(0, y);
        else g.lineTo(w * x, y);
      }
      g.stroke();
    }
  }
}
