package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.owlplug.core.components.ApplicationDefaults;
import com.owlplug.core.utils.PlatformUtils;
import com.owlplug.plugin.services.PluginService;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;

public final class LibraryPane extends BorderPane {
  final Library db;
  final TabPane tabs = new TabPane();
  final Label info = new Label("Локальная библиотека");
  final TextField search = field("Поиск по названию, задаче, заметкам или ссылке   ·   Ctrl+F");
  final ComboBox<String> filter = new ComboBox<>(),
      sort = new ComboBox<>(),
      searches = new ComboBox<>();
  final ComboBox<String> spaces = new ComboBox<>();
  final ListView<Card> list = new ListView<>();
  final TilePane tiles = new TilePane(10, 10);
  final ToggleButton semantic = new ToggleButton("По задаче");
  TaskSearch model;
  final Map<String, TaskSearch.Hit> scores = new HashMap<>();
  final ToggleButton grid = new ToggleButton("Сетка");
  final StackPane catalog = new StackPane();
  final VBox details = new VBox(10);
  final TextArea input = new TextArea();
  final TextField workspace = field("Название пространства");
  final ListView<Row> preview = new ListView<>();
  final ComboBox<Batch> batches = new ComboBox<>();
  final Label summary = new Label(), domains = new Label();
  final PluginService plugins;
  final FeedPane discovery;
  private Bridge receiver;

  public void shutdown() {
    if (receiver != null) receiver.close();
    discovery.worker.close();
  }

  Batch draft;
  final VBox tools = new VBox(12);

  public static Node create(Node registries, PluginService plugins) {
    try {
      return new LibraryPane(
          new Library(Path.of(ApplicationDefaults.getUserDataDirectory(), "library")),
          registries,
          plugins);
    } catch (Exception e) {
      return new Label(
          "Не удалось открыть библиотеку. Проверьте профиль и резервные копии. "
              + e.getClass().getSimpleName());
    }
  }

  LibraryPane(Library db, Node registries, PluginService plugins) {
    this.db = db;
    this.plugins = plugins;
    setPadding(new Insets(10, 18, 12, 18));
    setCenter(tabs);
    info.setPadding(new Insets(10, 0, 0, 0));
    setBottom(info);
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    tabs.getTabs()
        .addAll(
            new Tab("Библиотека", collection()),
            new Tab("Импорт", importer()),
            new Tab("Данные", scroll(tools)),
            new Tab("Реестры OwlPlug", registries));
    discovery = new FeedPane(this);
    var watch = new Tab("Отслеживаю");
    watch.setOnSelectionChanged(
        e -> {
          if (watch.isSelected())
            Platform.runLater(
                () -> {
                  tabs.getSelectionModel().select(0);
                  filter.setValue("Отслеживаю");
                  results();
                });
        });
    tabs.getTabs()
        .addAll(
            2,
            List.of(
                new Tab("Лента", discovery.feed()),
                watch,
                new Tab("Источники", discovery.setup())));
    backups();
    tools
        .getChildren()
        .addAll(
            new Separator(),
            heading("Предложения агента"),
            button("Проверить очередь агента", this::proposal));
    if (plugins != null)
      tools
          .getChildren()
          .addAll(
              new Separator(),
              heading("Плагины"),
              wrap(
                  "Используется последний индекс Plugins. Компоненты без устойчивого идентификатора"
                      + " пропускаются."),
              flow(
                  button("Перепроверить связи", () -> syncInstalled(false)),
                  button(
                      "Добавить из индекса",
                      () -> {
                        if (confirm("Создать карточки активных компонентов из индекса?"))
                          syncInstalled(true);
                      })));
    if (plugins != null) {
      browser();
      discovery.worker.start();
    }
    addEventFilter(
        KeyEvent.KEY_PRESSED,
        e -> {
          if (e.isShortcutDown() && e.getCode() == KeyCode.F) {
            tabs.getSelectionModel().select(0);
            search.requestFocus();
            search.selectAll();
            e.consume();
          } else if (e.isShortcutDown()
              && e.getCode() == KeyCode.V
              && !(e.getTarget() instanceof TextInputControl)) {
            paste();
            e.consume();
          }
        });
    refresh();
  }

  interface Job {
    void run() throws Exception;
  }

  void run(Job job) {
    try {
      job.run();
    } catch (Exception ex) {
      info.setText(
          "Операция не выполнена · "
              + ex.getClass().getSimpleName()
              + " · проверьте файл и доступ к диску");
    }
  }

  Button button(String text, Job action) {
    var b = new Button(text);
    b.setOnAction(e -> run(action));
    return b;
  }

  static TextField field(String hint) {
    var f = new TextField();
    f.setPromptText(hint);
    return f;
  }

  static HBox row(Node... children) {
    var box = new HBox(8, children);
    box.setAlignment(Pos.CENTER_LEFT);
    return box;
  }

  static VBox column(Node... children) {
    var box = new VBox(10, children);
    box.setPadding(new Insets(14, 0, 6, 0));
    return box;
  }

  static FlowPane flow(Node... children) {
    return new FlowPane(8, 8, children);
  }

  static ScrollPane scroll(Node content) {
    var pane = new ScrollPane(content);
    pane.setFitToWidth(true);
    pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    return pane;
  }

  static Label heading(String text) {
    var label = new Label(text);
    label.setWrapText(true);
    label.getStyleClass().add("heading-3");
    return label;
  }

  static Label wrap(String text) {
    var l = new Label(text);
    l.setWrapText(true);
    return l;
  }

  static <T> void cells(ListView<T> view, Function<T, Node> render) {
    view.setCellFactory(
        v ->
            new ListCell<>() {
              @Override
              protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(empty || item == null ? null : render.apply(item));
              }
            });
  }

  boolean confirm(String message) {
    var a = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.CANCEL, ButtonType.OK);
    a.initOwner(getScene().getWindow());
    a.setHeaderText("OwlPlugX");
    return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
  }

  Path choose(boolean save, String name) {
    var f = new FileChooser();
    f.setInitialFileName(name);
    File file =
        save ? f.showSaveDialog(getScene().getWindow()) : f.showOpenDialog(getScene().getWindow());
    return file == null ? null : file.toPath();
  }

  void export(String name, byte[] bytes) throws Exception {
    Path p = choose(true, name);
    if (p != null) {
      atomic(p, bytes);
      info.setText("Экспорт завершён");
    }
  }

  static void open(String url) {
    if (!key(url).isEmpty() && !sensitive(url)) PlatformUtils.openDefaultBrowser(url);
  }

  private Node collection() {
    search.setId("library-search");
    spaces.setMaxWidth(170);
    spaces.setPromptText("Пространства");
    spaces.setOnAction(e -> results());
    HBox.setHgrow(search, Priority.ALWAYS);
    filter
        .getItems()
        .addAll(
            "Все", "Избранное", "Отслеживаю", "Установлено", "Попробовать", "Проверено", "Архив");
    filter.setValue("Все");
    sort.getItems().addAll("Сначала новые", "По названию", "Сначала старые");
    sort.getSelectionModel().selectFirst();
    search.textProperty().addListener((o, a, b) -> results());
    filter.setOnAction(e -> results());
    sort.setOnAction(e -> results());
    searches.setPromptText("Подборки");
    searches.setOnAction(
        e -> {
          if (searches.getValue() != null)
            search.setText(db.view().searches.get(searches.getValue()));
        });
    list.setId("library-cards");
    list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    list.setPlaceholder(
        column(
            heading("Сохраните первую находку"),
            wrap("Скопируйте ссылки в Vivaldi и нажмите Ctrl+V."),
            button("Открыть импорт", () -> tabs.getSelectionModel().select(1))));
    cells(
        list,
        c -> {
          var title = new Label((c.favorite ? "★  " : "") + c.label());
          title.setStyle("-fx-font-weight:bold;");
          var subtitle =
              new Label(
                  (c.installed.isEmpty() ? "" : "●  ")
                      + String.join("  ", c.author, c.note.isBlank() ? c.url : c.note, c.tags)
                          .strip());
          subtitle.setOpacity(.72);
          var body = new VBox(4, title, subtitle);
          body.setPadding(new Insets(7, 5, 7, 5));
          body.maxWidthProperty().bind(list.widthProperty().subtract(42));
          return body;
        });
    list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> show(b));
    var gallery = scroll(tiles);
    tiles.setPadding(new Insets(6));
    tiles.setPrefTileWidth(186);
    catalog.getChildren().addAll(list, gallery);
    list.visibleProperty().bind(grid.selectedProperty().not());
    gallery.visibleProperty().bind(grid.selectedProperty());
    grid.setOnAction(e -> results());
    semantic.setOnAction(e -> results());
    semantic.setTooltip(
        new Tooltip("Локальный поиск по 16 звуковым темам на русском и английском"));
    var split = new SplitPane(catalog, scroll(details));
    split.setDividerPositions(.56);
    details.setPadding(new Insets(14));
    VBox.setVgrow(split, Priority.ALWAYS);
    return column(
        row(search, button("Вставить ссылки", this::paste)),
        flow(
            grid,
            semantic,
            spaces,
            filter,
            sort,
            searches,
            button(
                "+ Подборка",
                () -> {
                  String q = search.getText().strip();
                  if (!q.isEmpty()) {
                    db.change(d -> d.searches.put(q, q));
                    refresh();
                  }
                }),
            button(
                "★ Выбранные",
                () -> {
                  var ids =
                      list.getSelectionModel().getSelectedItems().stream().map(c -> c.id).toList();
                  db.change(
                      d ->
                          ids.forEach(
                              id -> {
                                var c = d.cards.get(id);
                                c.favorite = true;
                                c.edited = true;
                              }));
                  refresh();
                })),
        split);
  }

  void results() {
    if (filter.getValue() == null || sort.getValue() == null) return;
    var current = list.getSelectionModel().getSelectedItem();
    var matches = new ArrayList<Card>();
    boolean rank = semantic.isSelected() && !search.getText().isBlank();
    scores.clear();
    var snapshot = db.view();
    if (rank) model = new TaskSearch(snapshot.cards.values());
    var vector = TaskSearch.vector(search.getText());
    var space = spaces.getValue();
    var subset = new HashSet<String>();
    if (space != null && !space.equals("Все пространства")) {
      for (Batch b : db.view().batches.values())
        if (space.equals(b.name)) for (Row r : b.rows) subset.add(r.card);
    }
    for (Card c : snapshot.cards.values()) {
      if (space != null && !space.equals("Все пространства") && !subset.contains(c.id)) continue;
      boolean ok =
          switch (filter.getValue()) {
            case "Все" -> true;
            case "Избранное" -> c.favorite;
            case "Отслеживаю" -> c.watch;
            case "Установлено" -> !c.installed.isBlank();
            default -> filter.getValue().equals(c.status);
          };
      if (!ok) continue;
      if (rank) scores.put(c.id, model.score(vector, c.id));
      if ((rank && scores.get(c.id).score() >= .32) || Catalog.matches(c, search.getText()))
        matches.add(c);
    }
    if (sort.getSelectionModel().getSelectedIndex() == 0) Collections.reverse(matches);
    if (sort.getSelectionModel().getSelectedIndex() == 1)
      matches.sort(Comparator.comparing(Card::label, String.CASE_INSENSITIVE_ORDER));
    if (rank)
      matches.sort(Comparator.comparingDouble((Card c) -> scores.get(c.id).score()).reversed());
    list.getItems().setAll(matches);
    if (current != null && matches.contains(db.view().cards.get(current.id)))
      list.getSelectionModel().select(db.view().cards.get(current.id));
    else list.getSelectionModel().selectFirst();
    tiles.getChildren().clear();
    if (grid.isSelected())
      for (Card c : matches) {
        var tile =
            button("", () -> list.getSelectionModel().clearAndSelect(list.getItems().indexOf(c)));
        var title = wrap(c.label());
        title.setMaxWidth(154);
        title.setMaxHeight(44);
        var image = c.cover.isBlank() ? heading(c.category) : Covers.image(c.cover, 154);
        var frame = new StackPane(image);
        frame.setPrefSize(154, 96);
        var tag = new Label(c.facts.getOrDefault("domain", c.author));
        tag.setMaxWidth(154);
        tag.setOpacity(.68);
        tile.setGraphic(new VBox(6, frame, title, tag));
        tile.setPrefSize(182, 210);
        tiles.getChildren().add(tile);
      }
    if (matches.isEmpty()) show(null);
    info.setText("Найдено " + matches.size() + "  ·  В библиотеке " + db.view().cards.size());
  }

  void show(Card c) {
    var nodes = details.getChildren();
    nodes.clear();
    if (c == null) {
      nodes.add(wrap("Выберите запись для просмотра и редактирования."));
      return;
    }
    if (!c.cover.isBlank()) nodes.add(Covers.image(c.cover, 250));
    if (scores.containsKey(c.id) && scores.get(c.id).score() > 0) {
      nodes.add(wrap("По задаче · " + scores.get(c.id).reason()));
    } else if (!search.getText().isBlank()) {
      var fields = new ArrayList<String>();
      for (String word : search.getText().toLowerCase(Locale.ROOT).split(" ")) {
        if (word.isBlank()) continue;
        if (c.note.toLowerCase(Locale.ROOT).contains(word)) fields.add("заметка");
        if (c.title.toLowerCase(Locale.ROOT).contains(word)) fields.add("название");
        if (c.tags.toLowerCase(Locale.ROOT).contains(word)) fields.add("теги");
      }
      nodes.add(
          wrap(
              "Совпадение · "
                  + (fields.isEmpty()
                      ? "контекст и связанные термины"
                      : String.join(", ", new LinkedHashSet<>(fields)))));
    }
    var name = field("Название");
    name.setText(c.title);
    var note = new TextArea(c.note);
    note.setWrapText(true);
    note.setPrefRowCount(3);
    note.setPromptText("Зачем сохранил");
    var tags = field("Теги, звучание, применение");
    tags.setText(c.tags);
    var project = field("Проект");
    project.setText(c.project);
    var favorite = new CheckBox("Избранное");
    favorite.setSelected(c.favorite);
    var watch = new CheckBox("Следить");
    watch.setSelected(c.watch);
    var owned = new CheckBox("Лицензия");
    owned.setSelected(c.owned);
    var state = new ComboBox<String>();
    state.getItems().setAll("В библиотеке", "Попробовать", "Проверено", "Архив");
    state.setValue(c.status.isEmpty() ? "В библиотеке" : c.status);
    nodes.addAll(
        heading(c.label()),
        wrap(
            String.join(
                "  ",
                c.author,
                c.version,
                c.installed.isBlank()
                    ? "Установка не подтверждена"
                    : "В индексе · " + c.installed)),
        wrap(
            c.category
                + " · "
                + c.facts.getOrDefault("titleOrigin", "")
                + " "
                + c.facts.getOrDefault("versionHint", "")),
        wrap(c.description),
        wrap(c.quote),
        name,
        note,
        tags,
        project,
        flow(favorite, watch, owned),
        flow(
            state,
            button(
                "Сохранить",
                () -> {
                  db.change(
                      d -> {
                        Card target = d.cards.get(c.id);
                        target.title = name.getText();
                        target.note = note.getText();
                        target.tags = tags.getText();
                        target.project = project.getText();
                        target.favorite = favorite.isSelected();
                        target.watch = watch.isSelected();
                        target.owned = owned.isSelected();
                        target.status = state.getValue();
                        target.edited = true;
                      });
                  refresh();
                  info.setText("Изменения сохранены");
                })));
    nodes.removeIf(n -> n instanceof Label l && l.getText().isBlank());
    for (String url : c.links) {
      var link = new Hyperlink(url);
      link.setWrapText(true);
      link.setOnAction(e -> open(url));
      nodes.add(link);
    }
    if (!c.demo.isBlank()) nodes.add(button("Демо", () -> open(c.demo)));
    var related = new VBox(8);
    related
        .getChildren()
        .add(
            wrap(
                "Ctrl + щелчок по записям в списке, затем объедините публикации одного продукта."
                    + " Ссылки и заметки останутся раздельными."));
    related
        .getChildren()
        .add(
            button(
                "Связать выбранные",
                () -> {
                  var ids =
                      list.getSelectionModel().getSelectedItems().stream().map(x -> x.id).toList();
                  if (ids.size() < 2) {
                    info.setText("Выберите минимум две записи в списке");
                    return;
                  }
                  db.change(d -> Products.link(d, ids));
                  refresh();
                }));
    if (!c.product.isBlank()) {
      for (var x : db.view().cards.values())
        if (x.product.equals(c.product)) {
          related
              .getChildren()
              .add(wrap(x.saved.substring(0, 10) + " · " + x.label() + " " + x.version));
          if (!x.url.isEmpty())
            related.getChildren().add(button("Перейти к публикации", () -> open(x.url)));
        }
      related
          .getChildren()
          .add(
              button(
                  "Отделить эту запись",
                  () -> {
                    db.change(d -> Products.separate(d, c.id));
                    refresh();
                  }));
    }
    var alternatives = Products.suggestions(db.view(), c);
    for (var x : alternatives)
      related
          .getChildren()
          .add(
              column(
                  wrap("Возможное совпадение · " + x.label()),
                  flow(
                      button(
                          "Связать",
                          () -> {
                            db.change(d -> Products.link(d, List.of(c.id, x.id)));
                            refresh();
                          }),
                      button(
                          "Не предлагать",
                          () -> {
                            db.change(d -> Products.ignore(d, c.id, x.id));
                            refresh();
                          }))));
    var groupPane =
        new TitledPane(
            "Продукт и релизы"
                + (alternatives.isEmpty() ? "" : " · " + alternatives.size() + " совп."),
            related);
    groupPane.setExpanded(false);
    nodes.add(groupPane);
    if (c.watch) nodes.add(watchEditor(c));
    if (plugins != null) nodes.add(button("Связать с компонентом…", () -> bindComponent(c)));
    nodes.add(
        button(
            "Добавить руководство…",
            () -> {
              var file = choose(false, "");
              if (file == null) return;
              var dialog = new Dialog<ButtonType>();
              dialog.initOwner(getScene().getWindow());
              var source = field("Источник, издатель или URL");
              var version = field("Версия документа");
              var lang = field("Язык");
              dialog.setHeaderText("Локальная копия PDF, HTML или Markdown");
              dialog.getDialogPane().setContent(column(source, version, lang));
              dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
              if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                db.attach(c.id, file, source.getText(), version.getText(), lang.getText());
                refresh();
              }
            }));
    for (var m : c.manuals)
      nodes.add(
          wrap(
              m.file()
                  + " · "
                  + m.version()
                  + " · "
                  + m.language()
                  + " · "
                  + m.source()
                  + (Files.isRegularFile(db.root.resolve("documents").resolve(m.sha256()))
                      ? ""
                      : " · отсутствует файл")));
    var log = new VBox(6, wrap(c.saved + " · " + c.fetch));
    c.facts.forEach(
        (k, v) -> {
          if (!v.isBlank()) log.getChildren().add(wrap(k + " · " + v));
        });
    for (Batch b : db.view().batches.values())
      for (Row r : b.rows)
        if (r.card.equals(c.id))
          log.getChildren()
              .add(wrap(b.name + "  " + b.time + "\n" + r.title + " " + r.quote + " " + r.note));
    for (String entry : c.history) log.getChildren().add(wrap(entry));
    var more = new TitledPane("История и источники", log);
    more.setExpanded(false);
    nodes.add(more);
  }

  void paste() {
    String text = Clipboard.getSystemClipboard().getString();
    tabs.getSelectionModel().select(1);
    if (text != null) input.setText(text);
    input.requestFocus();
  }

  private Node importer() {
    workspace.setPrefColumnCount(18);
    input.setId("library-input");
    input.setPromptText("Вставьте ссылки из Vivaldi по Ctrl+V, по одной в строке");
    input.setPrefRowCount(4);
    input
        .textProperty()
        .addListener(
            (o, a, b) ->
                run(
                    () -> {
                      draft = null;
                      preview.getItems().clear();
                      summary.setText("");
                      domains.setText("");
                      if (!b.isBlank()) {
                        draft = db.preview(workspace.getText(), parse(b));
                        preview.getItems().setAll(draft.rows);
                        summarize();
                      }
                    }));
    cells(
        preview,
        r -> {
          var check = new CheckBox();
          check.setSelected(r.selected);
          check.setDisable(r.key.isBlank() || sensitive(r.raw));
          check.setOnAction(
              e -> {
                r.selected = check.isSelected();
                summarize();
              });
          String state =
              switch (r.state) {
                case "new" -> "Новая";
                case "duplicate" -> "Повтор";
                case "existing" -> "Уже есть";
                case "alias" -> "Та же ссылка";
                case "invalid" -> "Неверный адрес";
                case "private" -> "Скрыто";
                default -> r.state;
              };
          var text = new Label(state + "   " + (sensitive(r.raw) ? "[скрыто]" : r.raw));
          text.maxWidthProperty().bind(preview.widthProperty().subtract(90));
          return row(check, text);
        });
    preview.setPlaceholder(
        wrap("Здесь появится список для проверки. Вкладки останутся открытыми."));
    VBox.setVgrow(preview, Priority.ALWAYS);
    Button commit =
        button(
            "Сохранить выбранные",
            () -> {
              if (draft == null) return;
              if (!Set.of("Markdown", "MCP").contains(draft.name))
                draft.name = workspace.getText().isBlank() ? "Vivaldi" : workspace.getText();
              var saved = db.save(draft);
              input.clear();
              preview.getItems().clear();
              draft = null;
              summary.setText("");
              domains.setText("");
              refresh();
              batches.setValue(saved);
              search.clear();
              filter.setValue("Все");
              spaces.setValue(saved.name);
              tabs.getSelectionModel().select(0);
              info.setText(
                  "Учтено строк "
                      + saved.rows.size()
                      + "  ·  В библиотеке "
                      + db.view().cards.size()
                      + "  ·  Отчёт в разделе «Импорт»");
            });
    commit.setId("library-save");
    commit.getStyleClass().add("accent");
    batches.setMaxWidth(350);
    return column(
        heading("Импорт из Vivaldi"),
        wrap("Рабочие пространства  →  правая кнопка по пространству  →  Копировать все ссылки"),
        flow(
            workspace,
            button("Вставить", this::paste),
            button(
                "TXT / HTML / JSON",
                () -> {
                  Path p = choose(false, "");
                  if (p != null && Files.size(p) < 16_000_000) input.setText(Files.readString(p));
                }),
            button(
                "Obsidian…",
                () -> {
                  var files = new FileChooser();
                  files
                      .getExtensionFilters()
                      .add(new FileChooser.ExtensionFilter("Markdown", "*.md"));
                  var selected = files.showOpenMultipleDialog(getScene().getWindow());
                  if (selected != null) {
                    input.clear();
                    draft = Notes.preview(db, selected.stream().map(File::toPath).toList());
                    preview.getItems().setAll(draft.rows);
                    summarize();
                  }
                }),
            button(
                "Очистить поле",
                () -> {
                  input.clear();
                  draft = null;
                  preview.getItems().clear();
                  summary.setText("");
                  domains.setText("");
                })),
        input,
        summary,
        domains,
        preview,
        flow(
            commit,
            button("Все", () -> selectRows(true)),
            button("Снять выбор", () -> selectRows(false))),
        new Separator(),
        flow(
            batches,
            button(
                "Ссылки",
                () -> {
                  if (batches.getValue() != null)
                    export("links.txt", lines(batches.getValue()).getBytes(UTF_8));
                }),
            button(
                "Отчёт",
                () -> {
                  if (batches.getValue() != null)
                    export(
                        "report.json",
                        JSON.writerWithDefaultPrettyPrinter()
                            .writeValueAsBytes(
                                JSON.readTree(db.portable())
                                    .path("batches")
                                    .path(batches.getValue().id)));
                }),
            button(
                "Откатить",
                () -> {
                  if (batches.getValue() != null
                      && confirm("Откатить выбранную партию? Более поздние правки сохранятся.")) {
                    db.undo(batches.getValue().id);
                    refresh();
                  }
                })));
  }

  void selectRows(boolean value) {
    if (draft == null) return;
    draft.rows.forEach(r -> r.selected = value && !r.key.isEmpty() && !sensitive(r.raw));
    preview.refresh();
    summarize();
  }

  void summarize() {
    var rows = draft.rows;
    var hosts =
        rows.stream()
            .filter(r -> r.kind.equals("url") && !r.key.isBlank() && !sensitive(r.raw))
            .map(r -> URI.create(r.key).getAuthority())
            .distinct()
            .toList();
    var counts = rows.stream().collect(Collectors.groupingBy(r -> r.state, Collectors.counting()));
    summary.setText(
        "Строк "
            + rows.size()
            + " · Адресов "
            + rows.stream().filter(r -> !r.key.isBlank() && r.kind.equals("url")).count()
            + " · Выбрано "
            + rows.stream().filter(r -> r.selected).count()
            + " · Повторы "
            + counts.getOrDefault("duplicate", 0L)
            + " · Уже есть "
            + counts.getOrDefault("existing", 0L)
            + " · Проблемы "
            + (counts.getOrDefault("invalid", 0L) + counts.getOrDefault("private", 0L)));
    domains.setText(
        "Доменов " + hosts.size() + "   " + String.join("   ", hosts.stream().limit(6).toList()));
    domains.setTooltip(new Tooltip(String.join("\n", hosts)));
  }

  TitledPane watchEditor(Card c) {
    var r = c.rules;
    var versions = new CheckBox("Версии");
    versions.setSelected(r.versions);
    var prices = new CheckBox("Цены");
    prices.setSelected(r.prices);
    var discussions = new CheckBox("Обсуждения");
    discussions.setSelected(r.discussions);
    var currency = field("Валюта");
    currency.setText(r.currency);
    var price = field("Порог цены");
    price.setText(r.threshold);
    var edition = field("Редакция из данных магазина");
    edition.setText(r.edition);
    var device = field("Устройство");
    device.setText(r.device);
    var revision = field("Ревизия");
    revision.setText(r.revision);
    var changes = field("Ссылка на изменения");
    changes.setText(r.changes);
    var box =
        column(
            wrap("Раз в сутки · " + c.facts.getOrDefault("watch", "Ожидание")),
            flow(versions, prices, discussions),
            row(price, currency),
            edition,
            device,
            revision,
            changes,
            button(
                "Применить правила",
                () -> {
                  if (!price.getText().isBlank()) new java.math.BigDecimal(price.getText());
                  if (!changes.getText().isBlank()
                      && (key(changes.getText()).isBlank() || sensitive(changes.getText())))
                    throw new IOException();
                  db.change(
                      d -> {
                        var rule = d.cards.get(c.id).rules;
                        rule.versions = versions.isSelected();
                        rule.prices = prices.isSelected();
                        rule.discussions = discussions.isSelected();
                        rule.currency = currency.getText().strip();
                        rule.threshold = price.getText();
                        rule.edition = edition.getText();
                        rule.device = device.getText();
                        rule.revision = revision.getText();
                        rule.changes = changes.getText();
                        rule.next = 0;
                      });
                  refresh();
                }));
    if (!r.changes.isBlank()) box.getChildren().add(button("Изменения", () -> open(r.changes)));
    if (!r.observations.isEmpty()) {
      var o = r.observations.getLast();
      box.getChildren()
          .add(wrap(o.time() + " · " + o.version() + " " + o.price() + " " + o.currency()));
      if (!o.last().isBlank())
        box.getChildren().add(button("Последний видимый комментарий", () -> open(o.last())));
    }
    if ("offline".equals(c.fetch))
      box.getChildren().setAll(wrap("Локальная запись. Сетевой опрос отключён."));
    var panel = new TitledPane("Отслеживание · " + c.history.size(), box);
    panel.setExpanded(false);
    return panel;
  }

  void proposal() throws IOException {
    var folder = db.root.resolve("inbox");
    if (Files.isDirectory(folder) && !Files.isSymbolicLink(folder))
      try (var files = Files.list(folder)) {
        for (Path p : files.sorted().toList()) {
          String uid = p.getFileName().toString().replaceFirst("[.]json$", "");
          if (!uid.matches("[0-9a-f-]{36}")
              || db.view().batches.containsKey(uid)
              || Files.isSymbolicLink(p)
              || !Files.isRegularFile(p)
              || Files.size(p) > 100000) continue;
          var json = JSON.readTree(Files.readAllBytes(p));
          var url = json.path("urls").path(0).asText();
          if (key(url).isBlank() || sensitive(url)) continue;
          input.clear();
          draft = db.preview("MCP", List.of(url));
          draft.id = uid;
          var item = draft.rows.getFirst();
          item.note = json.path("note").asText();
          item.meta.put("tags", json.path("tags").asText());
          item.meta.put("project", json.path("project").asText());
          item.meta.put("mode", "offline");
          preview.getItems().setAll(draft.rows);
          summarize();
          domains.setText(
              "Предложение агента · "
                  + item.note
                  + " · "
                  + item.meta.get("tags")
                  + " · "
                  + item.meta.get("project"));
          tabs.getSelectionModel().select(1);
          return;
        }
      }
    info.setText("Новых предложений нет");
  }

  public void syncInstalled(boolean create) {
    if (!create && db.view().cards.values().stream().noneMatch(c -> !c.components.isEmpty()))
      return;
    Thread.startVirtualThread(
        () -> {
          try {
            var components = Installed.snapshot(plugins.getAllPlugins());
            db.backup(true);
            db.change(d -> Installed.sync(d, components, create));
            Platform.runLater(
                () -> {
                  refresh();
                  info.setText("Компонентов в индексе · " + components.size());
                });
          } catch (Exception e) {
            Platform.runLater(() -> info.setText("Индекс недоступен"));
          }
        });
  }

  void bindComponent(Card c) {
    var all = Installed.snapshot(plugins.getAllPlugins());
    var available = all.stream().filter(p -> !p.key().isEmpty() && p.active()).toList();
    if (available.isEmpty()) {
      info.setText("Нет распознанных компонентов в индексе Plugins");
      return;
    }
    var choice = new ChoiceDialog<>(available.getFirst(), available);
    choice.setHeaderText("Связать компонент с этой карточкой");
    choice.initOwner(getScene().getWindow());
    choice
        .showAndWait()
        .ifPresent(
            component ->
                run(
                    () -> {
                      if (db.view().cards.values().stream()
                              .anyMatch(
                                  x -> !x.id.equals(c.id) && x.components.contains(component.key()))
                          && !confirm("Перенести связь с другой карточки?")) return;
                      db.change(d -> Installed.link(d, c.id, component, all));
                      refresh();
                    }));
  }

  void browser() {
    var state = new Label();
    tools.getChildren().addAll(new Separator(), heading("Vivaldi и Chromium"), state);
    try {
      var bridge =
          new Bridge(
              db,
              39147,
              () ->
                  Platform.runLater(
                      () -> {
                        if (!(getScene().getFocusOwner() instanceof TextInputControl)) refresh();
                        info.setText(
                            "Данные получены из браузера · " + db.view().cards.size() + " записей");
                      }));
      receiver = bridge;
      sceneProperty()
          .addListener(
              (o, old, scene) -> {
                if (scene != null)
                  scene
                      .windowProperty()
                      .addListener(
                          (obs, a, w) -> {
                            if (w != null)
                              w.addEventHandler(
                                  javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> bridge.close());
                          });
              });
      state.setText(bridge.paired() ? "Код активен" : "Ожидание подключения");
      var code = field("Код для настроек расширения");
      code.setEditable(false);
      tools
          .getChildren()
          .addAll(
              code,
              flow(
                  button(
                      "Создать новый код",
                      () -> {
                        code.setText(bridge.pair());
                        code.requestFocus();
                        code.selectAll();
                        state.setText("Скопируйте код в расширение. Предыдущий код отозван.");
                      }),
                  button(
                      "Отозвать доступ",
                      () -> {
                        bridge.revoke();
                        code.clear();
                        state.setText("Отключено");
                      }),
                  button("Обновить список", this::refresh)));
    } catch (IOException e) {
      state.setText("Порт 39147 недоступен. Проверьте, запущена ли другая копия.");
    }
  }

  void backups() {
    tools.setPadding(new Insets(16));
    tools
        .getChildren()
        .addAll(
            heading("Метаданные страниц"),
            wrap(
                "Публичные страницы запрашиваются без cookies. При включении обрабатываются также"
                    + " новые записи. Пауза действует после текущего запроса."),
            flow(
                button(
                    "Начать / продолжить",
                    () -> {
                      db.change(d -> d.enrich = true);
                      info.setText("Загрузка включена");
                    }),
                button(
                    "Пауза",
                    () -> {
                      db.change(d -> d.enrich = false);
                      info.setText("Обработка приостановлена");
                    }),
                button(
                    "Повторить ошибки",
                    () ->
                        db.change(
                            d -> {
                              d.cards.values().stream()
                                  .filter(
                                      c ->
                                          !c.url.isEmpty()
                                              && !c.fetch.equals("OK")
                                              && !c.fetch.equals("offline"))
                                  .forEach(c -> c.fetch = "pending");
                              d.enrich = true;
                            })),
                button(
                    "Отменить",
                    () ->
                        db.change(
                            d -> {
                              d.enrich = false;
                              d.cards.values().stream()
                                  .filter(c -> c.fetch.equals("pending"))
                                  .forEach(c -> c.fetch = "cancelled");
                            }))),
            heading("Резервные копии"),
            wrap("Профиль библиотеки  ·  " + db.root),
            flow(
                button(
                    "Архив ZIP",
                    () -> {
                      var target = choose(true, "OwlPlugX.zip");
                      if (target != null) {
                        db.archive(target);
                        info.setText("Архив создан");
                      }
                    }),
                button("JSON", () -> export("library-export.json", db.portable())),
                button("CSV", () -> export("library.csv", db.csv())),
                button(
                    "Восстановить",
                    () -> {
                      Path p = choose(false, "");
                      if (p != null
                          && confirm(
                              "Заменить библиотеку из ZIP или JSON? Перед заменой будет сделана"
                                  + " резервная копия.")) {
                        db.restore(p);
                        refresh();
                        info.setText("Восстановлено записей " + db.view().cards.size());
                      }
                    })),
            wrap(
                "Автоматически сохраняются 10 последних копий в папке backups. Ссылки с признаками"
                    + " секретов скрываются при экспорте."),
            button(
                "Удалить коллекцию…",
                () -> {
                  if (confirm(
                      "Будет сохранена резервная копия в backups. Удалить все карточки и журнал"
                          + " импорта?")) {
                    db.backup(true);
                    db.change(
                        d -> {
                          d.cards.clear();
                          d.batches.clear();
                        });
                    refresh();
                  }
                }));
  }

  void refresh() {
    model = null;
    discovery.refresh();
    String before = spaces.getValue();
    var names = new LinkedHashSet<String>();
    names.add("Все пространства");
    for (var b : db.view().batches.values()) if ("saved".equals(b.state)) names.add(b.name);
    spaces.getItems().setAll(names);
    spaces.setValue(names.contains(before) ? before : "Все пространства");
    var history = new ArrayList<>(db.view().batches.values());
    Collections.reverse(history);
    batches.getItems().setAll(history);
    batches.getSelectionModel().selectFirst();
    searches.getItems().setAll(db.view().searches.keySet());
    results();
  }
}
