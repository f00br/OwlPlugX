package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static com.owlplug.library.LibraryPane.*;
import static com.owlplug.library.PublicPages.*;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import org.jsoup.Jsoup;
import org.jsoup.parser.Parser;

final class FeedPane {
  final LibraryPane ui;
  final Library db;
  final Discovery worker;
  final ListView<News> news = new ListView<>();
  final ListView<Source> sources = new ListView<>();
  final TextField query = field("Search by title, author or source");
  final CheckBox unread = new CheckBox("Unread only"), hidden = new CheckBox("Show hidden only");
  final TextField address = field("Blog, RSS or Atom URL, or owner/repo"),
      selector = field("Article link CSS selector (optional)");
  final ComboBox<String> presets = new ComboBox<>();
  final Spinner<Integer> minutes = new Spinner<>(15, 10080, 360, 15);
  final ComboBox<String> candidates = new ComboBox<>();
  final Label sample = wrap("");
  private Map<String, String> savedIds = Map.of();
  private long previewRequest;

  FeedPane(LibraryPane ui) {
    this.ui = ui;
    db = ui.db;
    worker =
        new Discovery(
            db,
            message ->
                Platform.runLater(
                    () -> {
                      ui.backgroundRefresh();
                      ui.info.setText(message);
                    }));
    worker.onArtwork(
        (id, message) ->
            Platform.runLater(
                () -> {
                  ui.artworkChanged(id);
                  ui.info.setText(message);
                }));
  }

  Button action(String name, Job job) {
    return ui.button(name, job);
  }

  void refresh() {
    var snapshot = db.view();
    savedIds = Library.index(snapshot);
    String q = query.getText().strip().toLowerCase(Locale.ROOT);
    var items =
        snapshot.feed.values().stream()
            .filter(n -> n.hidden == hidden.isSelected() && (!unread.isSelected() || !n.read))
            .filter(
                n ->
                    (n.title + " " + n.source + " " + n.author)
                        .toLowerCase(Locale.ROOT)
                        .contains(q))
            .sorted(Comparator.comparing((News n) -> n.seen).reversed())
            .toList();
    news.getItems().setAll(items);
    sources.getItems().setAll(snapshot.sources.values());
    if (items.isEmpty()) {
      if (q.isEmpty() && !hidden.isSelected() && !unread.isSelected()) {
        news.setPlaceholder(
            wrap(
                snapshot.sources.isEmpty()
                    ? "Add a feed in Sources or collect visible posts with the browser extension."
                    : "No posts yet. Check the connection status in Sources."));
      } else {
        news.setPlaceholder(
            column(
                wrap("No posts match these filters."),
                action(
                    "Clear filters",
                    () -> {
                      hidden.setSelected(false);
                      unread.setSelected(false);
                      query.clear();
                      refresh();
                    })));
      }
    }
  }

  void update() {
    if (db.view().sources.values().stream().noneMatch(s -> !s.paused)) {
      ui.info.setText("Add or resume a subscription in Sources to refresh the feed.");
      return;
    }
    ui.info.setText("Refreshing sources…");
    worker.executor.execute(
        () -> {
          for (var s : db.view().sources.values())
            if (!s.paused) {
              try {
                worker.refresh(s);
              } catch (IOException e) {
                Platform.runLater(() -> ui.info.setText("Could not save feed changes"));
              }
            }
        });
  }

  Node feed() {
    query.textProperty().addListener((o, a, b) -> refresh());
    HBox.setHgrow(query, Priority.ALWAYS);
    unread.setOnAction(e -> refresh());
    hidden.setOnAction(e -> refresh());
    cells(
        news,
        n -> {
          var title = heading((n.read ? "" : "●  ") + (n.title.isBlank() ? n.url : n.title));
          var saved = db.view().cards.get(savedIds.get(key(n.url)));
          var saveButton = action(saved == null ? "Save" : "Saved", () -> save(n, false));
          saveButton.setDisable(saved != null);
          var buttons =
              flow(
                  saveButton,
                  saved != null && saved.watch
                      ? action(
                          "Stop watching",
                          () -> {
                            db.change(
                                d -> {
                                  var card = d.cards.get(saved.id);
                                  card.watch = false;
                                  card.edited = true;
                                });
                            ui.refresh();
                            ui.info.setText("Removed from Watchlist · Still in My Library");
                          })
                      : action("Watch", () -> save(n, true)),
                  action("Open", () -> open(n.url)),
                  action(
                      n.read ? "Mark unread" : "Mark read",
                      () -> {
                        db.change(d -> d.feed.get(key(n.url)).read = !n.read);
                        refresh();
                      }),
                  action(
                      n.hidden ? "Restore" : "Hide",
                      () -> {
                        db.change(d -> d.feed.get(key(n.url)).hidden = !n.hidden);
                        refresh();
                      }));
          var box = column(title, wrap(n.source + "   " + n.date + "  " + n.author), buttons);
          box.maxWidthProperty().bind(news.widthProperty().subtract(50));
          return box;
        });
    VBox.setVgrow(news, Priority.ALWAYS);
    return column(row(query, action("Refresh", this::update)), flow(unread, hidden), news);
  }

  void save(News n, boolean watch) throws IOException {
    String existing = Library.index(db.view()).get(key(n.url));
    final String id;
    if (existing == null) {
      var b = db.preview(n.source, List.of(n.url));
      b.rows.getFirst().title = n.title;
      id = db.save(b).rows.getFirst().card;
    } else {
      id = existing;
    }
    db.change(
        d -> {
          d.feed.get(key(n.url)).read = true;
          var c = d.cards.get(id);
          if (watch) {
            c.watch = true;
            c.edited = true;
          }
          if (!n.date.isBlank()) c.facts.putIfAbsent("published", n.date);
          c.facts.putIfAbsent("discovered", n.seen);
        });
    ui.refresh();
    ui.info.setText(watch ? "Saved to Watchlist" : "Saved");
  }

  void inspect() {
    String url = Discovery.address(address.getText()), css = selector.getText().strip();
    long request = ++previewRequest;
    sample.setText("Looking for feeds…");
    candidates.getItems().clear();
    Thread.startVirtualThread(
        () -> {
          try {
            var doc = fetch(url, null).document();
            var urls = new LinkedHashSet<>(discover(doc));
            var items = articles(doc, css);
            urls.add(url);
            var titles =
                items.stream().limit(3).map(n -> n.title).collect(Collectors.joining("\n"));
            Platform.runLater(
                () -> {
                  if (request != previewRequest) return;
                  candidates.getItems().setAll(urls);
                  candidates.getSelectionModel().selectFirst();
                  sample.setText("Articles found · " + items.size() + "\n" + titles);
                });
          } catch (Exception e) {
            Platform.runLater(
                () -> {
                  if (request != previewRequest) return;
                  sample.setText(
                      Discovery.error(e) + " · Try an RSS feed or collect posts in Vivaldi");
                });
          }
        });
  }

  void add(List<String> urls) throws IOException {
    String css = selector.getText().strip();
    if (css.length() > 140 || css.contains(":") || css.contains("~"))
      throw new IOException("selector");
    List<Source> created = new ArrayList<>();
    for (String url : urls) {
      Source s = new Source();
      s.url = safe(Discovery.address(url)).toString();
      s.minutes = minutes.getValue();
      s.selector = css;
      created.add(s);
    }
    db.change(d -> created.forEach(s -> d.sources.putIfAbsent(s.url, s)));
    refresh();
    ui.info.setText("Sources · " + db.view().sources.size());
  }

  Node setup() {
    presets.setPromptText("Suggested feeds");
    presets
        .getItems()
        .addAll(
            "https://audioz.download/rss.xml",
            "https://audiosex.pro/forums/-/index.rss",
            "https://audiosex.pro/forums/mixing-and-mastering.60/index.rss",
            "https://www.kvraudio.com/rss/kvr_news_top.rss",
            "https://www.kvraudio.com/rss/kvr_latestindb.rss",
            "https://www.kvraudio.com/rss/kvr_kvr-marketplace-offers.rss",
            "https://bedroomproducersblog.com/feed/",
            "https://synthanatomy.com/feed/",
            "https://www.gearnews.com/feed/",
            "https://cdm.link/feed/",
            "https://www.synthtopia.com/feed/",
            "https://www.adsrsounds.com/feed/");
    presets.setOnAction(e -> address.setText(presets.getValue()));
    for (var input : List.of(address, selector))
      input
          .textProperty()
          .addListener(
              (o, a, b) -> {
                previewRequest++;
                candidates.getItems().clear();
                sample.setText("");
              });
    HBox.setHgrow(address, Priority.ALWAYS);
    candidates.setMaxWidth(440);
    presets.setMaxWidth(300);
    candidates.setPromptText("Detected feeds");
    minutes.setPrefWidth(110);
    cells(
        sources,
        s -> {
          var box =
              column(
                  heading(s.url),
                  wrap(
                      (s.social ? "Social API" : "Web feed")
                          + "  ·  "
                          + (s.paused ? "Paused" : "Every " + s.minutes + " min")),
                  wrap(
                      "Last success  "
                          + (s.success.isEmpty() ? "Never" : s.success)
                          + "   "
                          + s.error
                          + (s.error.isBlank()
                              ? ""
                              : " · Check the URL or collect posts in Vivaldi")),
                  flow(
                      action(
                          s.paused ? "Resume" : "Pause",
                          () -> {
                            db.change(d -> d.sources.get(s.url).paused = !s.paused);
                            refresh();
                          }),
                      action(
                          "Unsubscribe",
                          () -> {
                            if (s.social) Files.deleteIfExists(Social.secret(db, s.url));
                            db.change(d -> d.sources.remove(s.url));
                            refresh();
                          })));
          box.maxWidthProperty().bind(sources.widthProperty().subtract(52));
          return box;
        });
    sources.setPlaceholder(
        wrap("No subscriptions yet. Choose a suggested feed or paste a URL above."));
    VBox.setVgrow(sources, Priority.ALWAYS);
    return column(
        flow(presets, new Label("Interval (minutes)"), minutes),
        row(address, action("Preview", this::inspect)),
        selector,
        flow(
            candidates,
            action(
                "Subscribe",
                () ->
                    add(
                        List.of(
                            candidates.getValue() == null
                                ? address.getText()
                                : candidates.getValue())))),
        sample,
        sources,
        flow(
            action("Refresh", this::update),
            action("Export OPML", this::exportOpml),
            action("Import OPML", this::importOpml),
            action("X / Instagram API", this::social)));
  }

  void social() throws Exception {
    var dialog = new Dialog<ButtonType>();
    dialog.initOwner(ui.getScene().getWindow());
    dialog.setHeaderText("Connect a social account · Windows");
    var provider = new ComboBox<String>();
    provider.getItems().setAll("X", "Instagram");
    provider.setValue("X");
    var profile = field("@handle or profile URL");
    var account = field("Instagram Business account ID (numeric)");
    account.visibleProperty().bind(provider.valueProperty().isEqualTo("Instagram"));
    account.managedProperty().bind(account.visibleProperty());
    var token = new PasswordField();
    token.setPromptText("Bearer token");
    dialog
        .getDialogPane()
        .setContent(
            column(
                wrap(
                    "Use an authorized account with a free API quota. New subscriptions start"
                        + " paused. Windows protects the token locally with DPAPI."),
                provider,
                profile,
                account,
                token));
    dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
    var source = new Source();
    source.social = true;
    source.paused = true;
    source.url = Social.profile(provider.getValue(), profile.getText());
    Social.configure(db, source.url, token.getText().strip(), account.getText().strip());
    token.clear();
    db.change(d -> d.sources.put(source.url, source));
    refresh();
  }

  void exportOpml() throws Exception {
    var doc =
        Jsoup.parse(
            "<opml version='2.0'><head><title>OwlPlugX</title></head><body/></opml>",
            "",
            Parser.xmlParser());
    for (String url : db.view().sources.keySet())
      doc.selectFirst("body")
          .appendElement("outline")
          .attr("xmlUrl", url)
          .attr("type", "rss")
          .attr("text", url);
    ui.export("sources.opml", doc.outerHtml().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  void importOpml() throws Exception {
    var p = ui.choose(false, "");
    if (p == null || Files.size(p) > 1_000_000) return;
    var urls =
        Jsoup.parse(Files.readString(p), "", Parser.xmlParser())
            .select("outline[xmlUrl]")
            .eachAttr("xmlUrl");
    if (urls.size() <= 100
        && ui.confirm("Subscribe to these sources (" + urls.size() + ") and start refreshing?"))
      add(urls);
  }
}
