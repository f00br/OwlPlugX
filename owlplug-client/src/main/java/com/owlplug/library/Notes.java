package com.owlplug.library;

import static com.owlplug.library.Library.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

/** Only the explicitly selected files are opened. Referenced attachments stay inert. */
final class Notes {
  private static final Pattern URL = Pattern.compile("https?://[^\\s<>\\]\\)\"']+");
  private static final Pattern WIKI = Pattern.compile("!?\\[\\[([^\\]]+)]]");
  private static final Pattern TAG = Pattern.compile("(?U)(?<!\\S)#([\\w/-]+)");

  static String matches(Pattern p, String body) {
    return p.matcher(body)
        .results()
        .map(x -> x.group(1))
        .distinct()
        .collect(Collectors.joining(", "));
  }

  static Batch preview(Library db, List<Path> files) throws IOException {
    if (files.isEmpty() || files.size() > 50) throw new IOException("Select up to 50 files");
    Path root = files.getFirst().toAbsolutePath().getParent().toRealPath();
    Batch batch = new Batch();
    batch.name = "Markdown";
    for (Path file : files) {
      if (!file.toRealPath().getParent().equals(root)
          || Files.isSymbolicLink(file)
          || !Files.isRegularFile(file)
          || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md")
          || Files.size(file) > 256000) throw new IOException("Invalid selection");
      String body = Files.readString(file).replace("\r\n", "\n");
      String title = file.getFileName().toString();
      var row = new Row();
      row.raw = title;
      row.title = title;
      row.note = body;
      row.kind = "markdown";
      row.key =
          "md:" + digest((title + "\n" + body).getBytes(java.nio.charset.StandardCharsets.UTF_8));
      row.selected = true;
      row.state =
          db.view().cards.values().stream().anyMatch(c -> row.key.equals(c.facts.get("markdown")))
              ? "existing"
              : "new";
      row.meta.put("modified", Files.getLastModifiedTime(file).toInstant().toString());
      row.meta.put("wiki", matches(WIKI, body));
      row.meta.put("tags", matches(TAG, body));
      int end = body.indexOf("\n---", 4);
      if (body.startsWith("---\n") && end > 0) {
        for (String s : body.substring(4, end).lines().toList()) {
          int colon = s.indexOf(':');
          if (colon > 0
              && Set.of("tags", "date", "created", "title", "aliases")
                  .contains(s.substring(0, colon)))
            row.meta.put(s.substring(0, colon), s.substring(colon + 1).strip());
        }
      }
      batch.rows.add(row);
      var links =
          URL.matcher(body)
              .results()
              .map(x -> x.group().replaceFirst("[.,;]+$", ""))
              .distinct()
              .toList();
      for (var link : db.preview(title, links).rows) {
        link.note = "[[ " + title + " ]]";
        link.meta.put("from", row.key);
        batch.rows.add(link);
      }
    }
    return batch;
  }

  static void apply(Data data, Row row) {
    Card c =
        data.cards.values().stream()
            .filter(x -> row.key.equals(x.facts.get("markdown")))
            .findFirst()
            .orElse(null);
    if (c == null) {
      c = new Card();
      c.facts.put("sourceType", "Markdown");
      c.fetch = "local";
      c.title = row.meta.getOrDefault("title", row.title);
      c.note = row.note;
      c.tags = row.meta.getOrDefault("tags", "");
      c.facts.putAll(row.meta);
      c.facts.put("markdown", row.key);
      Catalog.classify(c);
      row.state = "saved";
      data.cards.put(c.id, c);
    } else row.state = "existing";
    row.card = c.id;
  }
}
