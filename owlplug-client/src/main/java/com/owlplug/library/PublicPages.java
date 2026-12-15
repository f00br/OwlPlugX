package com.owlplug.library;

import static com.owlplug.library.Library.*;

import java.io.*;
import java.net.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.*;
import org.apache.hc.core5.util.Timeout;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.jsoup.parser.Parser;

final class PublicPages {
  record Page(
      String url,
      int status,
      String type,
      byte[] body,
      String etag,
      String modified,
      String location,
      long retry) {
    Document document() throws IOException {
      if (status != 200) throw new IOException("HTTP " + status);
      boolean xml = type.contains("xml") || type.contains("rss") || type.contains("atom");
      Document doc =
          Jsoup.parse(
              new ByteArrayInputStream(body),
              null,
              url,
              xml ? Parser.xmlParser() : Parser.htmlParser());
      if (doc.selectFirst("form#challenge-form, #cf-challenge-running, #challenge-platform") != null
          || doc.title()
              .matches(
                  "(?i).*(just a moment|attention required|access denied|captcha|verify you are"
                      + " human).*")) throw new IOException("challenge");
      doc.select(
              "script:not([type=application/ld+json]),style,iframe,form,object,embed,noscript,.spoiler,.download,.mirrors,.password")
          .remove();
      return doc;
    }
  }

  static final class PublicDns extends SystemDefaultDnsResolver {
    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      var all = super.resolve(host);
      for (var a : all) {
        byte[] b = a.getAddress();
        int x = b[0] & 255, y = b[1] & 255;
        if (a.isSiteLocalAddress()
            || a.isLoopbackAddress()
            || a.isAnyLocalAddress()
            || a.isLinkLocalAddress()
            || a.isMulticastAddress()
            || (b.length == 4
                ? x == 0
                    || x >= 224
                    || x == 100 && y >= 64 && y <= 127
                    || x == 192 && (y == 0 || y == 88)
                    || x == 198 && (y == 18 || y == 19 || y == 51)
                    || x == 203 && y == 0
                    || x == 169 && y == 254
                : (x & 224) != 32 || x == 32 && (y == 1 || y == 2)))
          throw new UnknownHostException("non-public");
      }
      return all;
    }
  }

  static URI safe(String raw) throws IOException {
    if (key(raw).isBlank() || sensitive(raw)) throw new IOException("unsafe URL");
    URI u = URI.create(key(raw).split("#", 2)[0]);
    String host = u.getHost();
    if (host == null
        || !host.contains(".")
        || host.matches("(?i).*(\\.local\\.?|\\.localhost\\.?|\\.internal\\.?|\\.lan\\.?)$")
        || host.matches("[\\d.]+")
        || u.getPort() != -1
        || u.getPath().matches("(?i).*\\.(exe|zip|rar|7z|dmg|msi|torrent|iso|dll|vst3|pkg)$"))
      throw new IOException("blocked");
    return u;
  }

  static long retry(String text) {
    try {
      return Math.min(86400, Math.max(60, Long.parseLong(text)));
    } catch (Exception ignored) {
      try {
        return Math.max(
            60,
            Duration.between(
                    Instant.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME))
                .getSeconds());
      } catch (Exception invalid) {
        return 900;
      }
    }
  }

  static String header(HttpResponse response, String name) {
    var value = response.getFirstHeader(name);
    return value == null ? "" : value.getValue();
  }

  private static final Map<String, Long> NEXT = new ConcurrentHashMap<>();
  private static final Map<String, Long> COOLDOWNS = new ConcurrentHashMap<>();

  // Only server-requested pauses survive a restart. Routine per-request spacing is transient.
  static void restoreCooldowns(Data data) {
    if (data.sourceCooldowns == null) return;
    long now = System.currentTimeMillis();
    data.sourceCooldowns.forEach(
        (host, until) -> {
          if (until != null && until > now && host.matches("[a-z0-9.-]{1,253}"))
            COOLDOWNS.merge(host, until, Math::max);
        });
  }

  static void saveCooldowns(Data data) {
    restoreCooldowns(data);
    long now = System.currentTimeMillis();
    COOLDOWNS.entrySet().removeIf(entry -> entry.getValue() <= now);
    data.sourceCooldowns = new LinkedHashMap<>(COOLDOWNS);
  }

  static long resumeAt(String url) {
    if (url == null || url.isBlank() || COOLDOWNS.isEmpty()) return 0;
    String host = URI.create(key(url)).getHost();
    return host == null ? 0 : COOLDOWNS.getOrDefault(host, 0L);
  }

  static void respectRetry(String host, Page page) {
    if (page.status == 429 || page.status == 503)
      COOLDOWNS.merge(host, System.currentTimeMillis() + page.retry * 1000, Math::max);
  }

  private static synchronized void throttle(String host) throws IOException {
    if (COOLDOWNS.getOrDefault(host, 0L) > System.currentTimeMillis())
      throw new IOException("Retry-After");
    long delay = NEXT.getOrDefault(host, 0L) - System.currentTimeMillis();
    if (delay > 3500) throw new IOException("Retry-After");
    if (delay > 0)
      try {
        Thread.sleep(delay);
      } catch (InterruptedException e) {
        throw new InterruptedIOException();
      }
    long spacing = host.equals("audioz.download") ? 3400 : 1600;
    NEXT.put(host, System.currentTimeMillis() + spacing);
  }

  static Page fetch(String url, Source state) throws IOException {
    return request(url, state, false);
  }

  static Page request(String url, Source state, boolean image) throws IOException {
    return request(url, state, image, null);
  }

  static Page request(String url, Source state, boolean image, String token) throws IOException {
    URI u = safe(url);
    if (token != null
        && (!"https".equals(u.getScheme())
            || !Set.of("graph.facebook.com", "api.x.com").contains(u.getHost())))
      throw new IOException("blocked");
    for (int hop = 0; hop <= 4; hop++) {
      String host = u.getHost();
      throttle(host);
      var config =
          ConnectionConfig.custom()
              .setConnectTimeout(Timeout.ofSeconds(6))
              .setSocketTimeout(Timeout.ofSeconds(9))
              .build();
      var cm =
          PoolingHttpClientConnectionManagerBuilder.create()
              .setDnsResolver(new PublicDns())
              .setDefaultConnectionConfig(config)
              .build();
      try (var http =
          HttpClients.custom()
              .setConnectionManager(cm)
              .disableCookieManagement()
              .disableRedirectHandling()
              .disableAutomaticRetries()
              .setUserAgent("OwlPlugX/0.2 (+local RSS reader)")
              .build()) {
        var req = new HttpGet(u);
        if (image) req.addHeader("Accept", "image/jpeg, image/png, image/webp, image/gif");
        if (token != null) req.addHeader("Authorization", "Bearer " + token);
        if (state != null && hop == 0) {
          if (!state.etag.isEmpty()) req.addHeader("If-None-Match", state.etag);
          if (!state.modified.isEmpty()) req.addHeader("If-Modified-Since", state.modified);
        }
        String location = u.toString();
        var stop =
            Thread.startVirtualThread(
                () -> {
                  try {
                    Thread.sleep(16000);
                    req.cancel();
                  } catch (InterruptedException done) {
                  }
                });
        Page page;
        try {
          page =
              http.execute(
                  req,
                  r -> {
                    String type = header(r, "Content-Type").toLowerCase(Locale.ROOT);
                    byte[] bytes = {};
                    if (r.getCode() == 200) {
                      if (r.getEntity() == null
                          || (image
                              ? !type.matches("image/(png|jpeg|gif|webp)(;.*)?")
                              : !type.matches(
                                  "(text/html|application/(rss\\+xml|atom\\+xml|xml|xhtml\\+xml)|text/xml|application/json)(;.*)?"))) {
                        req.cancel();
                        throw new IOException("unsupported response");
                      }
                      bytes = r.getEntity().getContent().readNBytes(3_000_001);
                      if (bytes.length > 3_000_000) {
                        req.cancel();
                        throw new IOException("too large");
                      }
                    } else req.cancel();
                    return new Page(
                        location,
                        r.getCode(),
                        type,
                        bytes,
                        header(r, "ETag"),
                        header(r, "Last-Modified"),
                        header(r, "Location"),
                        retry(header(r, "Retry-After")));
                  });
        } finally {
          stop.interrupt();
        }
        respectRetry(host, page);
        if (token != null || !Set.of(301, 302, 303, 307, 308).contains(page.status)) return page;
        u = safe(u.resolve(page.location).toString());
      }
    }
    throw new IOException("redirects");
  }

  static String text(Element e, String selector) {
    Element v = e.selectFirst(selector);
    return v == null ? "" : v.text().strip();
  }

  static String meta(Element doc, String key) {
    var e = doc.selectFirst("meta[property='" + key + "'],meta[name='" + key + "']");
    return e == null ? "" : e.attr("content").strip();
  }

  static String publicLink(String url) {
    return key(url).isEmpty() || sensitive(url) ? "" : url;
  }

  static String excerpt(String text) {
    if (text.matches(
        "(?is).*(password|crack|keygen|mirror|пароль|скачать|rapidgator|katfile|download links).*"))
      return "";
    return text.substring(0, Math.min(650, text.length()));
  }

  static List<String> metadata(Card c, Page page) throws IOException {
    var doc = page.document();
    var images = Covers.candidates(doc, c.facts.getOrDefault("pageImage", ""));
    if (!images.isEmpty() && c.cover.isBlank()) c.image = images.getFirst();
    String title = meta(doc, "og:title");
    if (title.isBlank()) title = doc.title();
    if (title.isBlank()) title = text(doc, "h1");
    if (title.isBlank()) throw new IOException("no title");
    if (!c.edited) {
      if (!"Manual".equals(c.facts.get("titleOrigin"))) {
        c.title = Catalog.cleanTitle(title);
        c.facts.put("titleOrigin", "Page title");
      }
      String desc = meta(doc, "og:description");
      if (desc.isBlank()) desc = meta(doc, "description");
      c.description = excerpt(desc);
      c.author = excerpt(meta(doc, "author"));
      c.demo = publicLink(meta(doc, "og:video"));
      var canonical = doc.selectFirst("link[rel=canonical]");
      if (canonical != null) c.facts.put("canonical", publicLink(canonical.absUrl("href")));
      c.facts.put("published", meta(doc, "article:published_time"));
      var comments =
          doc.select("li.message[id^=post-],article.message[id^=post-],div[id^=comment-id-]");
      if (!comments.isEmpty()) {
        c.facts.put("comments", Integer.toString(comments.size()));
        c.facts.put("last", page.url().split("#", 2)[0] + "#" + comments.last().id());
      }
      for (var ld : doc.select("script[type=application/ld+json]").stream().limit(6).toList()) {
        try {
          if (ld.data().length() > 65536) continue;
          var json = JSON.readTree(ld.data());
          if (!Set.of("Product", "SoftwareApplication", "MusicApplication")
              .contains(json.path("@type").asText())) continue;
          c.facts.put("product", excerpt(json.path("name").asText()));
          c.facts.put("vendor", excerpt(json.path("brand").path("name").asText()));
          c.version = json.path("softwareVersion").asText();
          c.facts.put("price", json.path("offers").path("price").asText());
          c.facts.put("currency", json.path("offers").path("priceCurrency").asText());
          c.facts.put("platform", excerpt(json.path("operatingSystem").asText()));
        } catch (Exception malformed) {
          /* Untrusted optional metadata. */
        }
      }
      if (!c.facts.containsKey("tags"))
        c.tags = Catalog.tags(c.title + " " + c.description + " " + c.quote);
      Catalog.classify(c);
    }
    c.updated = now();
    c.fetch = "OK";
    return images;
  }

  static List<String> discover(Document doc) {
    return doc
        .select("link[rel=alternate][type*=rss],link[rel=alternate][type*=atom],a[href$=.rss]")
        .stream()
        .map(e -> publicLink(e.absUrl("href")))
        .filter(s -> !s.isEmpty())
        .distinct()
        .toList();
  }

  static List<News> articles(Document doc, String selector) {
    boolean xml = doc.selectFirst("rss,feed,rdf|RDF") != null;
    String query =
        xml
            ? "item,entry"
            : selector.isEmpty()
                ? "article h2 a[href],h2.entry-title a[href],h3.entry-title a[href],.news_title"
                    + " a[href],.title a[href],.structItem-title a[href],.discussionListItem h3"
                    + " a[href],.product-title a[href]"
                : selector;
    Map<String, News> unique = new LinkedHashMap<>();
    for (var e : doc.select(query)) {
      var n = new News();
      if (xml) {
        var link = e.selectFirst("link[rel=alternate],link:not([rel])");
        if (link == null) continue;
        n.url = link.hasAttr("href") ? link.absUrl("href") : link.text();
        n.title = Jsoup.parse(text(e, "title")).text();
        n.date = text(e, "pubDate,published,updated");
        n.author = text(e, "author,dc|creator");
      } else {
        var link = e.hasAttr("href") ? e : e.selectFirst("a[href]");
        if (link == null) continue;
        n.url = link.absUrl("href");
        n.title = link.text();
        var parent = e.closest("article,li,.news,.post");
        if (parent != null) n.date = text(parent, "time,.date");
      }
      if (publicLink(n.url).isBlank()
          || n.title.length() < 4
          || n.title.matches("(?i)^(download|mirror|скачать|password).*")
          || n.url.matches("(?i).*\\.(zip|rar|exe|torrent|dmg|msi)(\\?.*)?$")) continue;
      n.title = Catalog.cleanTitle(n.title);
      n.source = doc.location();
      unique.putIfAbsent(key(n.url), n);
      if (unique.size() >= 40) break;
    }
    return new ArrayList<>(unique.values());
  }
}
