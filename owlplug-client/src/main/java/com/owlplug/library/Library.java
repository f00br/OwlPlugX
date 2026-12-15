package com.owlplug.library;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.jsoup.Jsoup;

/** One transaction per new snapshot. Published snapshots are never modified in place. */
public final class Library {
  static final ObjectMapper JSON = new ObjectMapper();

  static String now() {
    return Instant.now().toString();
  }

  static String id() {
    return UUID.randomUUID().toString();
  }

  public record Manual(
      String sha256, String file, String source, String version, String language, String added) {}

  public static class Card {
    public String product = "";
    public Set<String> ignored = new LinkedHashSet<>();
    public Watch.Rules rules = new Watch.Rules();
    public List<Manual> manuals = new ArrayList<>();
    public String id = id(),
        title = "",
        url = "",
        note = "",
        quote = "",
        tags = "",
        project = "",
        saved = now(),
        author = "",
        description = "",
        version = "",
        image = "",
        demo = "",
        status = "",
        fetch = "pending",
        updated = "",
        category = "",
        installed = "",
        document = "",
        cover = "",
        customCover = "",
        customImage = "";
    public long retryAt;
    public int retries;

    String artwork() {
      return customCover.isBlank() ? cover : customCover;
    }

    public boolean edited, favorite, watch, owned;
    public Set<String> links = new LinkedHashSet<>(), components = new LinkedHashSet<>();
    public List<String> history = new ArrayList<>();
    public Map<String, String> facts = new LinkedHashMap<>();

    public String label() {
      return title.isBlank() ? url : title;
    }

    public String searchable() {
      return String.join(
              " ",
              label(),
              url,
              note,
              quote,
              tags,
              project,
              author,
              description,
              version,
              category,
              installed,
              status,
              links.toString(),
              history.toString(),
              facts.toString())
          .toLowerCase(Locale.ROOT);
    }
  }

  public static class Row {
    public String raw = "", key = "", state = "", card = "", title = "", quote = "", note = "";
    public boolean selected;
    public String kind = "url";
    public Map<String, String> meta = new LinkedHashMap<>();
  }

  public static class Batch {
    public String id = id(), name = "", time = now(), state = "pending";
    public List<Row> rows = new ArrayList<>();

    public String toString() {
      String label =
          "saved".equals(state) ? "saved" : "undone".equals(state) ? "undone" : "pending";
      return time.substring(0, Math.min(time.length(), 16)).replace("T", " ")
          + "  "
          + name
          + " · "
          + rows.size()
          + " · "
          + label;
    }
  }

  public static class Source {
    public String url = "", success = "", error = "", etag = "", modified = "", selector = "";
    public long next;
    public int minutes = 360;
    public boolean paused, social;
  }

  public static class News {
    public String title = "", url = "", date = "", source = "", seen = now(), author = "";
    public boolean read, hidden;
  }

  public static class Data {
    public int schema = 2;
    public Map<String, Card> cards = new LinkedHashMap<>();
    public Map<String, Batch> batches = new LinkedHashMap<>();
    public Map<String, News> feed = new LinkedHashMap<>();
    public Map<String, Source> sources = new LinkedHashMap<>();
    public Map<String, String> searches = new LinkedHashMap<>();
    public boolean enrich;
    public boolean autoEnrich = true, paused;
    public Map<String, Long> sourceCooldowns = new LinkedHashMap<>();
  }

  private static final Pattern SECRET =
      Pattern.compile(
          "(?i)[?&#;][^=&#;]*(?:token|secret|passw?o?r?d?|auth|session|credential|signature|api.?key|access.?key|code|sig|jwt|key|ticket|cookie)[^=&#;]*=|://[^/\\s]*@");

  static boolean sensitive(String raw) {
    try {
      return SECRET.matcher(URLDecoder.decode(raw, UTF_8)).find();
    } catch (Exception invalid) {
      return true;
    }
  }

  // Preserve fragment and meaningful query parameters including individual forum posts.
  static String key(String raw) {
    try {
      URI u = URI.create(raw.strip());
      String scheme = u.getScheme().toLowerCase(Locale.ROOT);
      if (!Set.of("http", "https").contains(scheme)
          || u.getRawAuthority() == null
          || u.getRawAuthority().contains("@")
          || raw.contains("\\")
          || raw.length() > 8192) return "";
      URL url = u.toURL();
      String host = IDN.toASCII(url.getHost(), IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
      if (host.isBlank() || url.getPort() > 65535 || host.contains("%")) return "";
      String q =
          u.getRawQuery() == null
              ? ""
              : String.join(
                  "&",
                  Arrays.stream(u.getRawQuery().split("&"))
                      .filter(v -> !v.matches("(?i)(utm_\\w+|fbclid|gclid)=.*"))
                      .toList());
      return scheme
          + "://"
          + host
          + (url.getPort() == -1 || url.getPort() == url.getDefaultPort()
              ? ""
              : ":" + url.getPort())
          + (u.getRawPath().isEmpty() ? "/" : u.getRawPath())
          + (q.isEmpty() ? "" : "?" + q)
          + (u.getRawFragment() == null ? "" : "#" + u.getRawFragment());
    } catch (Exception invalid) {
      return "";
    }
  }

  final Path root, file;
  private volatile Data data;

  Data view() {
    return data;
  }

  Library(Path root) throws IOException {
    this.root = Files.createDirectories(root);
    file = root.resolve("library.json");
    data = Files.exists(file) ? decode(Files.readAllBytes(file)) : new Data();
    for (Batch b : data.batches.values()) if ("pending".equals(b.state)) finish(b.id);
  }

  private static Data decode(byte[] input) throws IOException {
    int schema = JSON.readTree(input).path("schema").asInt();
    if (schema < 1 || schema > 2) throw new IOException("Unknown schema");
    Data d = JSON.readValue(input, Data.class);
    // v1 cards default to empty attachments. Upgrade in memory before the next commit.
    d.schema = 2;
    for (var e : d.cards.entrySet()) {
      Card c = e.getValue();
      Catalog.reclassify(c);
      c.status =
          switch (c.status) {
            case "В библиотеке" -> "Saved";
            case "Попробовать" -> "To try";
            case "Проверено" -> "Tried";
            case "Архив" -> "Archived";
            default -> c.status;
          };
      for (Manual m : c.manuals)
        if (!m.sha256().matches("[a-f0-9]{64}")) throw new IOException("Invalid document ID");
      if (!e.getKey().equals(c.id) || (!c.url.isEmpty() && key(c.url).isEmpty()))
        throw new IOException("Invalid card");
    }
    for (Batch batch : d.batches.values())
      for (Row r : batch.rows) {
        if (!r.card.isEmpty() && !d.cards.containsKey(r.card))
          throw new IOException("Broken reference");
      }
    for (var source : d.sources.values()) {
      if (source.minutes < 15
          || source.minutes > 10080
          || sensitive(source.url)
          || key(source.url).isEmpty()
          || source.selector.length() > 140
          || source.selector.contains(":")
          || source.selector.contains("~")) throw new IOException("Invalid source");
    }
    return d;
  }

  static void atomic(Path path, byte[] bytes) throws IOException {
    Path tmp = Files.createTempFile(path.toAbsolutePath().getParent(), "opx-", ".part");
    try {
      Files.write(tmp, bytes);
      try (FileChannel ch = FileChannel.open(tmp, WRITE)) {
        ch.force(true);
      }
      Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  synchronized void change(Consumer<Data> operation) throws IOException {
    Data next = JSON.convertValue(data, Data.class);
    operation.accept(next);
    next.cards.values().forEach(Catalog::reclassify);
    byte[] bytes = JSON.writeValueAsBytes(next);
    if (bytes.length >= 100_000_000) throw new IOException("Snapshot exceeds restore limit");
    if (Files.exists(file)) backup(false);
    atomic(file, bytes);
    data = next;
  }

  synchronized void backup(boolean force) throws IOException {
    Path dir = Files.createDirectories(root.resolve("backups"));
    try (var stream = Files.list(dir)) {
      var previous =
          stream
              .filter(p -> p.toString().endsWith(".json"))
              .sorted(Comparator.reverseOrder())
              .toList();
      if (!force
          && !previous.isEmpty()
          && System.currentTimeMillis() - Files.getLastModifiedTime(previous.getFirst()).toMillis()
              < 3600000) return;
      atomic(dir.resolve(System.currentTimeMillis() + ".json"), portable());
      for (int i = 9; i < previous.size(); i++) Files.deleteIfExists(previous.get(i));
    }
  }

  static List<String> parse(String input) throws IOException {
    String text = input.replaceFirst("^\uFEFF", "");
    if (text.stripLeading().startsWith("<") && text.toLowerCase(Locale.ROOT).contains("href")) {
      return Jsoup.parse(text).select("a[href]").eachAttr("href");
    }
    if (text.stripLeading().startsWith("{") || text.stripLeading().startsWith("[")) {
      var tree = JSON.readTree(text);
      var urls = tree.isArray() ? tree : tree.path("urls");
      if (!urls.isArray()) throw new IOException("Expected urls array");
      List<String> lines = new ArrayList<>();
      for (var url : urls)
        lines.add(url.isTextual() ? url.asText() : url.path("url").asText(url.toString()));
      return lines;
    }
    return text.lines().toList();
  }

  static Map<String, String> index(Data d) {
    Map<String, String> map = new HashMap<>();
    for (Card c : d.cards.values()) {
      if (!c.url.isBlank()) map.put(key(c.url), c.id);
      for (String url : c.links) map.put(key(url), c.id);
    }
    return map;
  }

  Batch preview(String name, List<String> lines) {
    Batch b = new Batch();
    b.name = name;
    var known = index(data);
    Set<String> seen = new HashSet<>(), keys = new HashSet<>();
    for (String line : lines) {
      Row r = new Row();
      r.raw = line;
      r.key = key(line);
      r.state =
          sensitive(line)
              ? "private"
              : r.key.isEmpty()
                  ? "invalid"
                  : !seen.add(line)
                      ? "duplicate"
                      : known.containsKey(r.key) ? "existing" : !keys.add(r.key) ? "alias" : "new";
      r.selected = !r.key.isEmpty() && !"private".equals(r.state);
      b.rows.add(r);
    }
    return b;
  }

  synchronized void stage(Batch batch) throws IOException {
    if (data.batches.containsKey(batch.id)) return;
    // Keep the reason and position but never retain credential-bearing addresses.
    for (Row row : batch.rows)
      if (sensitive(row.raw)) {
        row.raw = "[private]";
        row.key = "";
        row.state = "private";
        row.selected = false;
        row.title = row.quote = row.note = "";
        row.meta.clear();
      }
    backup(true);
    change(d -> d.batches.put(batch.id, JSON.convertValue(batch, Batch.class)));
  }

  synchronized Batch save(Batch batch) throws IOException {
    stage(batch);
    return finish(batch.id);
  }

  private Batch finish(String id) throws IOException {
    if (!"pending".equals(data.batches.get(id).state)) return data.batches.get(id);
    change(
        d -> {
          var known = index(d);
          Batch b = d.batches.get(id);
          for (Row r : b.rows) {
            if ("private".equals(r.state)) continue;
            if ("markdown".equals(r.kind)) {
              if (r.selected) Notes.apply(d, r);
              else r.state = "skipped";
              continue;
            }
            if (sensitive(r.raw)) {
              r.state = "private";
              continue;
            }
            r.key = key(r.raw);
            if (r.key.isEmpty()) {
              r.state = "invalid";
              continue;
            }
            if (!r.selected) {
              r.state = "skipped";
              continue;
            }
            Card c = d.cards.get(known.get(r.key));
            if (c == null) {
              c = new Card();
              c.url = r.raw.strip();
              c.title = r.title;
              c.note = r.note;
              c.facts.putAll(r.meta);
              if ("offline".equals(r.meta.get("mode"))) c.fetch = "offline";
              c.project = r.meta.getOrDefault("project", "");
              c.tags = r.meta.getOrDefault("tags", "");
              c.quote = r.quote;
              Catalog.classify(c);
              if (d.autoEnrich && !d.paused && "pending".equals(c.fetch)) d.enrich = true;
              d.cards.put(c.id, c);
              known.put(r.key, c.id);
              r.state = "saved";
            } else if (!"duplicate".equals(r.state)) {
              r.state = "existing";
              // Saving an already known article can supply a lazy image missing from an earlier
              // import.
              String visible = Covers.candidate(r.meta.get("pageImage"));
              if (!visible.isEmpty() && c.artwork().isEmpty() && !"offline".equals(c.fetch)) {
                c.facts.put("pageImage", visible);
                if (d.autoEnrich && !d.paused) {
                  Discovery.resetRetry(c);
                  if ("OK".equals(c.fetch)) c.facts.put("cover", "Pending");
                  else c.fetch = "pending";
                  d.enrich = true;
                }
              }
            }
            r.card = c.id;
            c.links.add(r.raw.strip());
          }
          b.state = "saved";
        });
    return data.batches.get(id);
  }

  void undo(String id) throws IOException {
    change(
        d -> {
          Batch b = d.batches.get(id);
          if (b == null || !"saved".equals(b.state)) return;
          Set<String> keep = new HashSet<>();
          for (Batch other : d.batches.values())
            if (b != other) for (Row row : other.rows) keep.add(row.card);
          for (Row r : b.rows) {
            Card c = d.cards.get(r.card);
            if (c != null && !c.edited && !keep.contains(c.id)) d.cards.remove(c.id);
            r.card = "";
          }
          b.state = "undone";
        });
  }

  static String lines(Batch b) {
    return String.join(
        "\n", b.rows.stream().map(r -> sensitive(r.raw) ? "[private]" : r.raw).toList());
  }

  byte[] portable() throws IOException {
    Data export = JSON.convertValue(data, Data.class);
    for (Batch b : export.batches.values())
      for (Row r : b.rows)
        if (sensitive(r.raw)) {
          r.raw = "[private]";
          r.key = "";
          r.title = r.note = r.quote = "";
          r.meta.clear();
        }
    return JSON.writeValueAsBytes(export);
  }

  static String digest(byte[] payload) throws IOException {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
    } catch (Exception ex) {
      throw new IOException(ex);
    }
  }

  void attach(String id, Path path, String source, String version, String language)
      throws IOException {
    String name = path.getFileName().toString();
    if (!name.matches("(?i).+\\.(pdf|html?|md)")
        || Files.size(path) > 32_000_000
        || Files.isSymbolicLink(path)
        || sensitive(source)) throw new IOException("Unsupported manual");
    byte[] bytes = Files.readAllBytes(path);
    var manual = new Manual(digest(bytes), name, source, version, language, now());
    atomic(Files.createDirectories(root.resolve("documents")).resolve(manual.sha256()), bytes);
    change(
        d -> {
          var c = d.cards.get(id);
          c.manuals.removeIf(old -> old.sha256().equals(manual.sha256()));
          c.manuals.add(manual);
          c.edited = true;
        });
  }

  static Set<String> hashes(Data snapshot) {
    var all = new LinkedHashSet<String>();
    for (var c : snapshot.cards.values()) for (var m : c.manuals) all.add(m.sha256());
    return all;
  }

  synchronized void archive(Path target) throws IOException {
    byte[] payload = portable();
    Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), "archive-", ".part");
    try {
      try (var zip = new ZipOutputStream(Files.newOutputStream(temp))) {
        zip.putNextEntry(new ZipEntry("library.json"));
        zip.write(payload);
        zip.closeEntry();
        zip.putNextEntry(new ZipEntry("SHA256"));
        zip.write(digest(payload).getBytes(UTF_8));
        zip.closeEntry();
        for (String hash : hashes(data)) {
          var file = root.resolve("documents").resolve(hash);
          if (!Files.isRegularFile(file) || Files.isSymbolicLink(file))
            throw new FileNotFoundException("Missing attachment");
          byte[] doc = Files.readAllBytes(file);
          if (!digest(doc).equals(hash)) throw new IOException("Checksum");
          zip.putNextEntry(new ZipEntry("documents/" + hash));
          zip.write(doc);
          zip.closeEntry();
        }
      }
      Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  synchronized void restore(Path source) throws IOException {
    if (source.toAbsolutePath().normalize().equals(file.toAbsolutePath().normalize()))
      throw new IOException();
    byte[] bytes;
    try (var stream = new BufferedInputStream(Files.newInputStream(source))) {
      stream.mark(4);
      boolean compressed = stream.read() == 'P';
      stream.reset();
      if (compressed) {
        try (var zip = new ZipInputStream(stream)) {
          if (!"library.json".equals(zip.getNextEntry().getName())) throw new IOException();
          bytes = zip.readNBytes(100_000_000);
          if (zip.getNextEntry() == null
              || !digest(bytes).equals(new String(zip.readNBytes(65), UTF_8)))
            throw new IOException();
          var expected = hashes(decode(bytes));
          long total = 0;
          while (!expected.isEmpty()) {
            var entry = zip.getNextEntry();
            if (entry == null || !entry.getName().startsWith("documents/"))
              throw new IOException("Missing attachment");
            String hash = entry.getName().substring(10);
            if (!expected.remove(hash)) throw new IOException("Unknown attachment");
            byte[] doc = zip.readNBytes(32_000_001);
            total += doc.length;
            if (doc.length > 32_000_000 || total > 2_000_000_000L || !hash.equals(digest(doc)))
              throw new IOException("Checksum");
            atomic(Files.createDirectories(root.resolve("documents")).resolve(hash), doc);
          }
        }
      } else bytes = stream.readNBytes(100_000_000);
    }
    Data next = decode(bytes);
    backup(true);
    atomic(file, JSON.writeValueAsBytes(next));
    data = next;
  }

  static String csv(String value) {
    if (value.stripLeading().matches("(?s)^[=+@-].*")) value = "'" + value;
    return "\"" + value.replace("\"", "\"\"") + "\"";
  }

  byte[] csv() {
    StringBuilder out =
        new StringBuilder(
            "\uFEFFid,title,url,note,tags,project,category,status,watch,favorite,saved\r\n");
    for (Card c : data.cards.values())
      out.append(
              String.join(
                  ",",
                  c.id,
                  csv(c.title),
                  csv(c.url),
                  csv(c.note),
                  csv(c.tags),
                  csv(c.project),
                  csv(c.category),
                  csv(c.status),
                  String.valueOf(c.watch),
                  String.valueOf(c.favorite),
                  c.saved))
          .append("\r\n");
    return out.toString().getBytes(UTF_8);
  }
}
