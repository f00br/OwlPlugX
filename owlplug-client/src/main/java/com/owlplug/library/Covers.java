package com.owlplug.library;

import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javafx.scene.image.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class Covers {
  static String download(String url) throws IOException {
    var page = PublicPages.request(url, null, true);
    if (page.status() != 200) throw new IOException("HTTP " + page.status());
    return thumbnail(page.body());
  }

  static String thumbnail(byte[] bytes) throws IOException {
    try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw new IOException("image type");
      var reader = readers.next();
      try {
        reader.setInput(in);
        int w = reader.getWidth(0), h = reader.getHeight(0);
        if (w < 16 || h < 16 || (long) w * h > 8000000) throw new IOException("dimensions");
        double scale = Math.min(1, Math.min(288.0 / w, 180.0 / h));
        var out =
            new BufferedImage(
                Math.max(1, (int) (w * scale)),
                Math.max(1, (int) (h * scale)),
                BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        try {
          g.drawImage(reader.read(0), 0, 0, out.getWidth(), out.getHeight(), null);
        } finally {
          g.dispose();
        }
        var stream = new ByteArrayOutputStream();
        ImageIO.write(out, "jpeg", stream);
        return Base64.getEncoder().encodeToString(stream.toByteArray());
      } finally {
        reader.dispose();
      }
    }
  }

  static ImageView image(String cover, int width) {
    var view = new ImageView();
    view.setFitWidth(width);
    view.setFitHeight(width * .60);
    view.setPreserveRatio(true);
    if (!cover.isEmpty() && cover.length() < 150000)
      try {
        view.setImage(
            new Image(
                new ByteArrayInputStream(Base64.getDecoder().decode(cover)),
                width,
                width * .60,
                true,
                true));
      } catch (IllegalArgumentException badData) {
        /* A broken thumbnail must not hide the card. */
      }
    return view;
  }
}
