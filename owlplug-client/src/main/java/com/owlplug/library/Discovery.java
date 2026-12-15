package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static com.owlplug.library.PublicPages.*;

import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

final class Discovery implements AutoCloseable {
  final Library db;
  final ScheduledExecutorService executor =
      Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
  final Consumer<String> status;
  private BiConsumer<String, String> coverStatus;

  void onArtwork(BiConsumer<String, String> callback) {
    coverStatus = callback;
  }

  @FunctionalInterface
  interface Reader {
    Page request(String url, boolean image) throws IOException;
  }

  private final Reader reader;
  private boolean waiting;

  Discovery(Library db, Consumer<String> status) {
    this(db, status, (url, image) -> request(url, null, image));
  }

  Discovery(Library db, Consumer<String> status, Reader reader) {
    this.db = db;
    this.status = status;
    this.reader = reader;
    restoreCooldowns(db.view());
  }

  void start() {
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            for (var s : db.view().sources.values()) {
              if (!s.paused && Math.max(s.next, resumeAt(s.url)) <= System.currentTimeMillis())
                refresh(s);
            }
            var watched =
                db.view().cards.values().stream()
                    .filter(
                        c ->
                            c.watch
                                && !c.url.isEmpty()
                                && !"offline".equals(c.fetch)
                                && Math.max(c.rules.next, resumeAt(c.url))
                                    <= System.currentTimeMillis())
                    .findFirst();
            if (watched.isPresent()) {
              Watch.check(db, watched.get());
              status.accept("Watchlist updated");
            }
            if (db.view().enrich) processNext();
          } catch (Exception problem) {
            status.accept("Check your storage and source connections");
          }
        },
        1,
        1,
        TimeUnit.SECONDS);
  }

  private static final List<Integer> RETRY_MINUTES = List.of(15, 60, 240, 720, 1440);

  static long due(Card c) {
    return Math.max(
        c.retryAt, Math.max(resumeAt(c.url), resumeAt(c.facts.getOrDefault("pageImage", c.image))));
  }

  private static boolean temporary(String failure) {
    return failure.matches(
        ".*(HTTP"
            + " (408|425|429|5[0-9][0-9])|Retry-After|UnknownHostException|ConnectException|SocketException|SocketTimeoutException|ConnectTimeoutException|NoHttpResponseException|ConnectionClosedException|InterruptedIOException)$");
  }

  private static void retry(Card c, String reason) {
    c.retryAt = 0;
    if (temporary(reason) && c.retries >= 0 && c.retries < RETRY_MINUTES.size()) {
      long delay = TimeUnit.MINUTES.toMillis(RETRY_MINUTES.get(c.retries++));
      c.retryAt = Math.max(due(c), System.currentTimeMillis() + delay);
    } else c.retries = 0;
  }

  static void resetRetry(Card c) {
    c.retryAt = 0;
    c.retries = 0;
  }

  private static boolean coverQueued(Card c) {
    return "OK".equals(c.fetch)
        && c.cover.isBlank()
        && (c.retryAt > 0 || "Pending".equals(c.facts.get("cover")));
  }

  static void queueCovers(Data d) {
    queueCovers(d, "", 0);
  }

  static void queueCovers(Data d, String host, long nextAt) {
    for (Card c : d.cards.values()) {
      if (!"OK".equals(c.fetch) || !c.artwork().isBlank() || c.url.isBlank()) continue;
      try {
        String source = safe(c.url).getHost();
        if (!host.isBlank() && !host.equals(source)) continue;
        if (nextAt > System.currentTimeMillis()) d.sourceCooldowns.merge(source, nextAt, Math::max);
      } catch (IOException | IllegalArgumentException blocked) {
        continue;
      }
      resetRetry(c);
      c.facts.put("cover", "Pending");
      d.enrich = true;
    }
  }

  static void cancelCovers(Data d) {
    for (Card c : d.cards.values()) {
      resetRetry(c);
      c.facts.remove("cover", "Pending");
    }
  }

  static boolean queued(Card c) {
    return !c.url.isBlank()
        && !"offline".equals(c.fetch)
        && !"local".equals(c.fetch)
        && (c.retryAt > 0 || "pending".equals(c.fetch) || coverQueued(c));
  }

  void processNext() throws IOException {
    restoreCooldowns(db.view());
    var pending = db.view().cards.values().stream().filter(Discovery::queued).toList();
    if (pending.isEmpty()) {
      waiting = false;
      // A browser import may arrive while the previous batch is finishing.
      db.change(
          d -> {
            if (d.cards.values().stream().noneMatch(Discovery::queued)) d.enrich = false;
          });
      status.accept("Library queue finished");
      return;
    }
    long resume = Long.MAX_VALUE;
    for (Card c : pending) {
      long next = due(c);
      if (next <= System.currentTimeMillis()) {
        waiting = false;
        enrich(c);
        return;
      }
      resume = Math.min(resume, next);
    }
    if (!waiting) {
      waiting = true;
      String time =
          DateTimeFormatter.ofPattern("HH:mm")
              .withZone(ZoneId.systemDefault())
              .format(Instant.ofEpochMilli(resume));
      status.accept("Source unavailable · retry at " + time);
    }
  }

  void enrich(Card c) throws IOException {
    if (!queued(c)) return;
    boolean coverOnly = coverQueued(c);
    Card next = JSON.convertValue(c, Card.class);
    String reason = "";
    var urls = new LinkedHashSet<String>();
    try {
      var page = reader.request(c.url, false);
      if (coverOnly)
        urls.addAll(Covers.candidates(page.document(), c.facts.getOrDefault("pageImage", "")));
      else urls.addAll(metadata(next, page));
    } catch (Exception e) {
      reason = error(e);
    }
    // A visible page may already have disappeared by the time its browser queue is delivered.
    urls.add(Covers.candidate(c.facts.getOrDefault("pageImage", "")));
    urls.add(Covers.candidate(next.image));
    urls.remove("");
    String issue = reason.isEmpty() ? "No artwork found" : reason;
    if (c.cover.isBlank()) {
      for (String url : urls.stream().limit(3).toList()) {
        try {
          next.cover = Covers.fromPage(reader.request(url, true));
          next.image = url;
          break;
        } catch (Exception unavailable) {
          issue = "Unavailable · " + error(unavailable);
          if (resumeAt(url) > System.currentTimeMillis()) break;
        }
      }
    }
    String failure = reason;
    String artwork = issue;
    db.change(
        d -> {
          saveCooldowns(d);
          mergeResult(d.cards.get(c.id), c, next, failure, artwork);
        });
    long pending = db.view().cards.values().stream().filter(Discovery::queued).count();
    String progress = "Library updated · " + pending + " remaining";
    if (coverOnly && coverStatus != null) coverStatus.accept(c.id, progress);
    else status.accept(progress);
  }

  // Never replace a whole card captured before network I/O. Notes, watches and manual categories
  // can change independently of the background request.
  static void mergeResult(Card current, Card before, Card next, String failure, String artwork) {
    if (current == null
        || !current.url.equals(before.url)
        || !queued(current)
        || !current.fetch.equals(before.fetch)) return;
    if (!coverQueued(before)) {
      current.fetch = failure.isEmpty() ? "OK" : failure;
      if (failure.isEmpty()) {
        current.updated = next.updated;
        if (!current.edited && !before.edited) {
          current.title = next.title;
          current.description = next.description;
          current.author = next.author;
          current.tags = next.tags;
          current.version = next.version;
          current.demo = next.demo;
          current.category = next.category;
          next.facts.forEach(
              (key, value) -> {
                if (Objects.equals(current.facts.get(key), before.facts.get(key)))
                  current.facts.put(key, value);
              });
        }
      }
    }
    if (current.cover.isBlank() && current.image.equals(before.image)) {
      current.cover = next.cover;
      current.image = next.image;
    }
    if (coverQueued(before) && !current.cover.isBlank()) resetRetry(current);
    else retry(current, !failure.isBlank() ? failure : current.cover.isBlank() ? artwork : "");
    if (current.cover.isBlank()) current.facts.put("cover", artwork);
    else current.facts.remove("cover");
  }

  String customImage(String link) throws IOException {
    var uri = safe(link);
    try {
      return Covers.fromPage(reader.request(uri.toString(), true));
    } finally {
      if (resumeAt(link) > System.currentTimeMillis()) db.change(PublicPages::saveCooldowns);
    }
  }

  static void override(Card c, String data, String url) {
    c.customCover = data;
    c.customImage = url;
    c.edited = true;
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
          saveCooldowns(d);
          var current = d.sources.get(s.url);
          if (current == null) return;
          s.paused = current.paused;
          d.sources.put(s.url, s);
          merge(d, list);
        });
    status.accept(
        s.error.isEmpty() ? "Feed updated · " + list.size() : "Source error · " + s.error);
  }

  public void close() {
    executor.shutdownNow();
  }
}
