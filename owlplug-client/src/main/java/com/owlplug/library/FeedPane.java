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
  final TextField query = field("Название, автор или источник");
  final CheckBox unread = new CheckBox("Непрочитанные"), hidden = new CheckBox("Скрытые");
  final TextField address = field("URL блога, RSS, Atom или owner/repo"),
      selector = field("CSS для ссылки на статью");
  final ComboBox<String> presets = new ComboBox<>();
  final Spinner<Integer> minutes = new Spinner<>(15, 10080, 360, 15);
  final ComboBox<String> candidates = new ComboBox<>();
  final Label sample = wrap("");

  FeedPane(LibraryPane ui) {
    this.ui = ui;
    db = ui.db;
    worker =
        new Discovery(
            db,
            message ->
                Platform.runLater(
                    () -> {
                      refresh();
                      ui.info.setText(message);
                    }));
  }

  Button action(String name, Job job) {
    return ui.button(name, job);
  }

  void refresh() {
    String q = query.getText().toLowerCase(Locale.ROOT);
    var items =
        db.view().feed.values().stream()
            .filter(n -> n.hidden == hidden.isSelected() && (!unread.isSelected() || !n.read))
            .filter(
                n ->
                    (n.title + " " + n.source + " " + n.author)
                        .toLowerCase(Locale.ROOT)
                        .contains(q))
            .sorted(Comparator.comparing((News n) -> n.seen.substring(0, 16)).reversed())
            .toList();
    news.getItems().setAll(items);
    sources.getItems().setAll(db.view().sources.values());
  }

  void update() {
    ui.info.setText("Идёт обновление источников…");
    worker.executor.execute(
        () -> {
          for (var s : db.view().sources.values())
            if (!s.paused) {
              try {
                worker.refresh(s);
              } catch (IOException e) {
                Platform.runLater(() -> ui.info.setText("Ошибка записи"));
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
          var title = heading((n.read ? "" : "●  ") + n.title);
          var buttons =
              flow(
                  action("Сохранить", () -> save(n, false)),
                  action("Следить", () -> save(n, true)),
                  action("Открыть", () -> open(n.url)),
                  action(
                      n.read ? "Не прочитано" : "Прочитано",
                      () -> {
                        db.change(d -> d.feed.get(key(n.url)).read = !n.read);
                        refresh();
                      }),
                  action(
                      n.hidden ? "Вернуть" : "Скрыть",
                      () -> {
                        db.change(d -> d.feed.get(key(n.url)).hidden = !n.hidden);
                        refresh();
                      }));
          var box = column(title, wrap(n.source + "   " + n.date + "  " + n.author), buttons);
          box.maxWidthProperty().bind(news.widthProperty().subtract(50));
          return box;
        });
    news.setPlaceholder(
        wrap("Добавьте ленту в «Источники» или соберите видимые новости через расширение."));
    VBox.setVgrow(news, Priority.ALWAYS);
    return column(row(query, action("Обновить", this::update)), flow(unread, hidden), news);
  }

  void save(News n, boolean watch) throws IOException {
    var b = db.preview(n.source, List.of(n.url));
    b.rows.getFirst().title = n.title;
    String id = db.save(b).rows.getFirst().card;
    db.change(
        d -> {
          d.feed.get(key(n.url)).read = true;
          var c = d.cards.get(id);
          if (watch) {
            c.watch = true;
            c.edited = true;
          }
          c.facts.put("published", n.date);
          c.facts.put("discovered", n.seen);
        });
    ui.refresh();
    ui.info.setText(watch ? "Сохранено · отслеживается" : "Сохранено");
  }

  void inspect() {
    String url = Discovery.address(address.getText()), css = selector.getText().strip();
    sample.setText("Проверка…");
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
                  candidates.getItems().setAll(urls);
                  candidates.getSelectionModel().selectFirst();
                  sample.setText("По введённому адресу найдено " + items.size() + "\n" + titles);
                });
          } catch (Exception e) {
            Platform.runLater(
                () ->
                    sample.setText(
                        Discovery.error(e) + " · попробуйте RSS или ручной сбор через Vivaldi"));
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
    ui.info.setText("Источников · " + db.view().sources.size());
  }

  Node setup() {
    presets.setPromptText("Проверенные адреса");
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
    address
        .textProperty()
        .addListener(
            (o, a, b) -> {
              candidates.getItems().clear();
              sample.setText("");
            });
    HBox.setHgrow(address, Priority.ALWAYS);
    candidates.setMaxWidth(440);
    presets.setMaxWidth(300);
    candidates.setPromptText("Обнаруженные каналы");
    minutes.setPrefWidth(110);
    cells(
        sources,
        s -> {
          var box =
              column(
                  wrap(s.url + "  ·  " + s.minutes + " мин"),
                  wrap(
                      "Успешно  "
                          + s.success
                          + "   "
                          + s.error
                          + (s.error.isBlank()
                              ? ""
                              : " · проверьте адрес или выберите ручной сбор")),
                  flow(
                      action(
                          s.paused ? "Продолжить" : "Пауза",
                          () -> {
                            db.change(d -> d.sources.get(s.url).paused = !s.paused);
                            refresh();
                          }),
                      action(
                          "Убрать подписку",
                          () -> {
                            if (s.social) Files.deleteIfExists(Social.secret(db, s.url));
                            db.change(d -> d.sources.remove(s.url));
                            refresh();
                          })));
          box.maxWidthProperty().bind(sources.widthProperty().subtract(52));
          return box;
        });
    VBox.setVgrow(sources, Priority.ALWAYS);
    return column(
        flow(presets, new Label("Интервал, мин"), minutes),
        row(address, action("Проверить", this::inspect)),
        selector,
        flow(
            candidates,
            action(
                "Подписаться",
                () ->
                    add(
                        List.of(
                            candidates.getValue() == null
                                ? address.getText()
                                : candidates.getValue())))),
        sample,
        sources,
        flow(
            action("Обновить", this::update),
            action("Экспорт OPML", this::exportOpml),
            action("Импорт OPML", this::importOpml),
            action("X / Instagram API", this::social)));
  }

  void social() throws Exception {
    var dialog = new Dialog<ButtonType>();
    dialog.initOwner(ui.getScene().getWindow());
    dialog.setHeaderText("Подключение API · Windows");
    var provider = new ComboBox<String>();
    provider.getItems().setAll("X", "Instagram");
    provider.setValue("X");
    var profile = field("@имя или адрес профиля");
    var account = field("Ваш числовой Instagram Business ID");
    var token = new PasswordField();
    token.setPromptText("Bearer token");
    dialog
        .getDialogPane()
        .setContent(
            column(
                wrap(
                    "Только при наличии прав и доступной бесплатной квоты. После добавления"
                        + " создаётся приостановленная подписка. Ключ хранится локально через"
                        + " DPAPI."),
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
        && ui.confirm("Добавить источники (" + urls.size() + ") и начать обновление?")) add(urls);
  }
}
