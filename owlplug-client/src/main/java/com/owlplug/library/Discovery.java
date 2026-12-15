package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static com.owlplug.library.PublicPages.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

final class Discovery implements AutoCloseable {
  final Library db;
  final ScheduledExecutorService executor =
      Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
  final Consumer<String> status;

  Discovery(Library db, Consumer<String> status) {
    this.db = db;
    this.status = status;
  }

  void start() {
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            for (var s : db.view().sources.values()) {
              if (!s.paused && s.next <= System.currentTimeMillis()) refresh(s);
            }
            var watched =
                db.view().cards.values().stream()
                    .filter(
                        c ->
                            c.watch
                                && !c.url.isEmpty()
                                && !"offline".equals(c.fetch)
                                && c.rules.next <= System.currentTimeMillis())
                    .findFirst();
            if (watched.isPresent()) {
              Watch.check(db, watched.get());
              status.accept("Обновлена история отслеживания");
            }
            if (db.view().enrich) {
              var c =
                  db.view().cards.values().stream()
                      .filter(x -> "pending".equals(x.fetch) && !x.url.isEmpty())
                      .findFirst();
              if (c.isPresent()) enrich(c.get());
              else {
                db.change(d -> d.enrich = false);
                status.accept("Обработка закончена");
              }
            }
          } catch (Exception problem) {
            status.accept("Проверьте доступ к диску и источникам");
          }
        },
        1,
        1,
        TimeUnit.SECONDS);
  }

  void enrich(Card c) throws IOException {
    String reason = "";
    Card next = JSON.convertValue(c, Card.class);
    try {
      var page = fetch(c.url, null);
      metadata(next, page);
      if (!next.image.isBlank() && !next.edited) {
        try {
          next.cover = Covers.download(next.image);
        } catch (IOException unavailable) {
          next.facts.put("cover", "Недоступна");
        }
      }
    } catch (Exception e) {
      reason = error(e);
    }
    String failure = reason;
    db.change(
        d -> {
          var current = d.cards.get(c.id);
          if (current == null || !"pending".equals(current.fetch)) return;
          if (!failure.isEmpty()) current.fetch = failure;
          else if (!current.edited) d.cards.put(c.id, next);
          else {
            current.fetch = "OK";
            current.updated = now();
          }
        });
    status.accept(
        "Осталось страниц · "
            + db.view().cards.values().stream().filter(x -> "pending".equals(x.fetch)).count());
  }

  static String error(Exception e) {
    String msg = Objects.toString(e.getMessage(), "");
    return msg.matches(
            "HTTP \\d+|challenge|unsupported response|too large|no title|blocked|unsafe"
                + " URL|Retry-After|no posts")
        ? msg
        : e.getClass().getSimpleName();
  }

  static String address(String value) {
    String url = value.strip();
    if (url.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) url = "https://github.com/" + url;
    if (url.matches("https://github.com/[^/]+/[^/]+/?"))
      url = url.replaceFirst("/$", "") + "/releases.atom";
    if (url.matches("https://(www\\.)?youtube.com/channel/[\\w-]+/?"))
      url =
          "https://www.youtube.com/feeds/videos.xml?channel_id="
              + url.replaceFirst("/$", "").replaceAll(".*/", "");
    return url;
  }

  static void merge(Data d, List<News> news) {
    for (News n : news) {
      News old = d.feed.putIfAbsent(key(n.url), n);
      if (old != null && old.title.equals(n.title)) continue;
      if (old != null) {
        old.title = n.title;
        old.date = n.date;
      }
      for (Card c : d.cards.values()) {
        if (!c.watch) continue;
        if (key(n.url).equals(key(c.url))
            || c.links.stream().anyMatch(s -> key(s).equals(key(n.url)))) {
          String event = n.title + " · " + n.date + " · " + n.source;
          if (!c.history.contains(event)) c.history.add(event);
        }
      }
    }
  }

  void refresh(Source input) throws IOException {
    Source s = JSON.convertValue(input, Source.class);
    List<News> list = new ArrayList<>();
    s.next = System.currentTimeMillis() + Math.max(15, s.minutes) * 60000L;
    try {
      if (s.social) {
        list.addAll(Social.fetch(db, s.url));
        if (list.isEmpty()) throw new IOException("no posts");
      } else {
        Page page = fetch(s.url, s);
        if (page.status() == 429 || page.status() == 503)
          s.next = Math.max(s.next, System.currentTimeMillis() + page.retry() * 1000);
        if (page.status() != 304) {
          list.addAll(articles(page.document(), s.selector));
          if (list.isEmpty()) throw new IOException("no posts");
          s.etag = page.etag();
          s.modified = page.modified();
        }
      }
      s.error = "";
      s.success = now();
    } catch (Exception e) {
      s.error = error(e);
    }
    db.change(
        d -> {
          var current = d.sources.get(s.url);
          if (current == null) return;
          s.paused = current.paused;
          d.sources.put(s.url, s);
          merge(d, list);
        });
    status.accept(
        s.error.isEmpty() ? "Лента обновлена · " + list.size() : "Ошибка источника · " + s.error);
  }

  public void close() {
    executor.shutdownNow();
  }
}
