package com.owlplug.library;

import static com.owlplug.library.Library.JSON;
import static com.owlplug.library.PublicPages.safe;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Prefer the publication's own artwork to generic social images and lazy-load placeholders. */
final class Covers {
  private static final Pattern PLACEHOLDER =
      Pattern.compile(
          "(?i)(?:^|[/_.-])(?:favicon|avatars?|logos?|icons?|blank|transparent|loading|"
              + "placeholder|pixels?|spacer|tracker|no[-_]?image|default[-_]?image)(?:[/_.-]|$)");

  static String candidate(String value) {
    if (value == null || value.isBlank()) return "";
    try {
      URI uri = safe(value);
      String path = uri.getPath();
      if (PLACEHOLDER.matcher(path).find()
          || path.matches("(?i).*\\.(svg|svgz|ico|avif|html?|zip|pdf|js|css)$")) return "";
      return uri.toString();
    } catch (IOException | IllegalArgumentException blocked) {
      return "";
    }
  }

  private static void add(Set<String> urls, String value) {
    if (urls.size() >= 3 || value == null || value.isBlank()) return;
    String url = candidate(value);
    if (!url.isBlank()) urls.add(url);
  }

  private static void add(Set<String> urls, Element img) {
    for (String attr : List.of("data-src", "data-lazy-src", "data-original", "src")) {
      if (img.attr(attr).isBlank()) continue;
      String url = candidate(img.absUrl(attr));
      if (!url.isBlank()) {
        urls.add(url);
        return;
      }
    }
  }

  private static void product(Set<String> urls, Document doc, JsonNode json) {
    if (!Set.of("Product", "SoftwareApplication", "MusicApplication")
        .contains(json.path("@type").asText())) return;
    var img = json.path("image");
    if (img.isArray()) img = img.path(0);
    String asset =
        img.isObject() ? img.path("url").asText(img.path("contentUrl").asText("")) : img.asText("");
    if (!asset.isBlank()) add(urls, URI.create(doc.baseUri()).resolve(asset).toString());
  }

  static List<String> candidates(Document doc, String visible) {
    var urls = new LinkedHashSet<String>();
    // Some publishers use the same og:image logo for every release.
    for (var img :
        doc.select("article .descr img, .product img[itemprop=image], main img[itemprop=image]")) {
      add(urls, img);
      if (!urls.isEmpty()) break;
    }
    for (var script : doc.select("script[type=application/ld+json]").stream().limit(6).toList()) {
      try {
        if (script.data().length() > 65536) continue;
        var root = JSON.readTree(script.data());
        product(urls, doc, root);
        var graph = root.isArray() ? root : root.path("@graph");
        if (graph.isArray())
          for (int i = 0; i < Math.min(20, graph.size()); i++) product(urls, doc, graph.path(i));
      } catch (IOException | IllegalArgumentException invalid) {
        // Malformed optional product data must not mask other candidates.
      }
    }
    add(urls, visible);
    for (String name :
        List.of("og:image:secure_url", "og:image", "twitter:image", "twitter:image:src")) {
      for (var meta : doc.select("meta[property='" + name + "'],meta[name='" + name + "']")) {
        if (urls.size() == 3) return List.copyOf(urls);
        if (!meta.attr("content").isBlank()) add(urls, meta.absUrl("content"));
      }
    }
    var link = doc.selectFirst("link[rel=image_src],link[itemprop=image]");
    if (link != null && !link.attr("href").isBlank()) add(urls, link.absUrl("href"));
    if (urls.size() < 3) {
      var img =
          doc.selectFirst(
              ".entry-content img, article figure img, .product-gallery img, main figure" + " img");
      if (img != null) add(urls, img);
    }
    return List.copyOf(urls);
  }

  static String fromPage(PublicPages.Page page) throws IOException {
    if (page.status() != 200) throw new IOException("HTTP " + page.status());
    return thumbnail(page.body());
  }

  static String thumbnail(byte[] bytes) throws IOException {
    if (bytes.length > 3_000_000) throw new IOException("too large");
    try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw new IOException("image type");
      var reader = readers.next();
      try {
        if (!Set.of("png", "jpeg", "gif", "webp")
            .contains(reader.getFormatName().toLowerCase(Locale.ROOT)))
          throw new IOException("image type");
        reader.setInput(in);
        int w = reader.getWidth(0);
        int h = reader.getHeight(0);
        if (w < 48 || h < 48 || (long) w * h > 8_000_000 || Math.max(w, h) > Math.min(w, h) * 6L)
          throw new IOException("dimensions");
        double scale = Math.min(1, Math.min(384.0 / w, 240.0 / h));
        int width = (int) Math.round(w * scale);
        int height = (int) Math.round(h * scale);
        var out = reader.read(0);
        do {
          int nextWidth = Math.max(width, out.getWidth() / 2);
          int nextHeight = Math.max(height, out.getHeight() / 2);
          var next = new BufferedImage(nextWidth, nextHeight, BufferedImage.TYPE_INT_RGB);
          var g = next.createGraphics();
          try {
            g.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(out, 0, 0, nextWidth, nextHeight, new Color(0x1b2028), null);
          } finally {
            g.dispose();
          }
          out = next;
        } while (out.getWidth() > width || out.getHeight() > height);
        var stream = new ByteArrayOutputStream();
        try (var buffer = new MemoryCacheImageOutputStream(stream)) {
          if (!ImageIO.write(out, "jpeg", buffer)) throw new IOException("JPEG writer");
        }
        String result = Base64.getEncoder().encodeToString(stream.toByteArray());
        if (result.length() >= 150000) throw new IOException("too large");
        return result;
      } finally {
        reader.dispose();
      }
    }
  }

  // The gallery refreshes as new cards arrive. Reuse decoded artwork across list, grid and details.
  private static final LinkedHashMap<String, Image> CACHE = new LinkedHashMap<>(128, .75f, true);

  static ImageView image(String cover, int width) {
    var view = new ImageView();
    view.setFitWidth(width);
    view.setFitHeight(width * .625);
    view.setPreserveRatio(true);
    view.setSmooth(true);
    if (cover != null && !cover.isEmpty() && cover.length() < 150000)
      try {
        var decoded = CACHE.get(cover);
        if (decoded == null) {
          decoded =
              new Image(
                  new ByteArrayInputStream(Base64.getDecoder().decode(cover)),
                  384,
                  240,
                  true,
                  true);
          if (decoded.isError()) return view;
          CACHE.put(cover, decoded);
          if (CACHE.size() > 128) CACHE.pollFirstEntry();
        }
        view.setImage(decoded);
      } catch (IllegalArgumentException badData) {
        // A broken thumbnail must not hide the card.
      }
    return view;
  }
}
