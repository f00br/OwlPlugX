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
  final Label info = new Label("Local library");
  final TextField search = field("Search finds, tags or notes    Ctrl+F");
  final ComboBox<String> filter = new ComboBox<>(),
      sort = new ComboBox<>(),
      category = new ComboBox<>();

  final ListView<Card> list = new ListView<>();

  final ToggleButton semantic = new ToggleButton("Sound search");
  TaskSearch model;
  final Map<String, TaskSearch.Hit> scores = new HashMap<>();
  final ToggleButton grid = new ToggleButton("Grid");
  final StackPane catalog = new StackPane();
  final VBox details = new VBox(10);
  final TextArea input = new TextArea();
  final TextField workspace = field("Batch name (optional)");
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
          "Cannot open the library. Check the profile and backups. "
              + e.getClass().getSimpleName());
    }
  }

  LibraryPane(Library db, Node registries, PluginService plugins) {
    this.db = db;
    this.plugins = plugins;
    getStyleClass().add("journal");
    getStylesheets().add(LibraryPane.class.getResource("/journal.css").toExternalForm());
    setPadding(new Insets(6, 18, 9, 18));
    setCenter(tabs);
    info.setPadding(new Insets(10, 0, 0, 0));
    setBottom(info);
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    tabs.getTabs()
        .addAll(
            new Tab("Library", collection()),
            new Tab("Import", importer()),
            new Tab("Data", scroll(tools)),
            new Tab("Registries", registries));
    discovery = new FeedPane(this);
    var libraryTab = tabs.getTabs().getFirst();
    var watch = new Tab("Watchlist");
    tabs.getTabs()
        .addAll(
            2,
            List.of(
                new Tab("Feed", discovery.feed()), watch, new Tab("Sources", discovery.setup())));
    tabs.getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, from, to) -> {
              if (to != watch && to != libraryTab) return;
              var other = to == watch ? libraryTab : watch;
              if (other.getContent() != null) {
                Node content = other.getContent();
                other.setContent(null);
                to.setContent(content);
              }
              watching = to == watch;
              resetView();
            });
    if (plugins != null) browser();
    backups();
    tools
        .getChildren()
        .addAll(
            new Separator(), heading("Agent inbox"), button("Review suggestions", this::proposal));
    if (plugins != null)
      tools
          .getChildren()
          .addAll(
              new Separator(),
              heading("Installed plugins"),
              wrap(
                  "Uses the latest Plugins index."
                      + " Components without a stable identifier are skipped."),
              flow(
                  button("Check links", () -> syncInstalled(false)),
                  button(
                      "Add from index",
                      () -> {
                        if (confirm("Create cards for active components in the index?"))
                          syncInstalled(true);
                      })));
    if (plugins != null) {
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
          "Unable to complete this action · "
              + ex.getClass().getSimpleName()
              + " · check the input and disk access");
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
      info.setText("Export complete");
    }
  }

  static void open(String url) {
    if (!key(url).isEmpty() && !sensitive(url)) PlatformUtils.openDefaultBrowser(url);
  }

  private static final String ALL = "All finds";
  private final VBox categoryList = new VBox(3);
  private final ListView<List<Card>> gallery = new ListView<>();
  private final ScrollPane inspector = scroll(details);
  private final Label total = new Label(), section = new Label();
  private final VBox empty = new VBox(12);
  private final MenuButton more = new MenuButton();
  private int columns = 1;
  private boolean watching, updating;
  private final Map<String, Draft> drafts = new HashMap<>();

  private record Draft(String name, String note, String tags, String project) {}

  private String selectedId = "";
  private final Map<String, Button> visibleTiles = new HashMap<>();

  private static <T extends Node> T styled(T node, String style) {
    node.getStyleClass().add(style);
    return node;
  }

  private static Label text(String value, String style) {
    return styled(new Label(value), style);
  }

  private static Region space() {
    var s = new Region();
    HBox.setHgrow(s, Priority.ALWAYS);
    return s;
  }

  private static void icon(ButtonBase b, String name, String hint) {
    b.setText("");
    b.setGraphic(Artwork.icon(name, 17));
    b.setAccessibleText(hint);
    b.setTooltip(new Tooltip(hint));
  }

  private static void display(Node n, boolean visible) {
    n.setVisible(visible);
    n.setManaged(visible);
  }

  private MenuItem item(String name, Job job) {
    var it = new MenuItem(name);
    it.setOnAction(e -> run(job));
    return it;
  }

  private void actions() {
    more.getItems()
        .setAll(
            item(
                "Save this search",
                () -> {
                  String q = search.getText().strip();
                  if (q.isEmpty()) {
                    info.setText("Type a search before saving it.");
                    return;
                  }
                  db.change(d -> d.searches.put(q, q));
                  actions();
                  info.setText("Search saved");
                }),
            item(
                "Favorite selection",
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
                }));
    if (!db.view().searches.isEmpty()) more.getItems().add(new SeparatorMenuItem());
    db.view().searches.forEach((k, v) -> more.getItems().add(item(k, () -> search.setText(v))));
  }

  private Node collection() {
    search.setId("library-search");
    search.setMinWidth(90);
    HBox.setHgrow(search, Priority.ALWAYS);
    filter
        .getItems()
        .addAll("All statuses", "Favorites", "Installed", "To try", "Tried", "Archived");
    filter.getSelectionModel().selectFirst();
    sort.getItems()
        .addAll("Audio first", "Newest first", "By name", "Oldest first", "Artwork first");
    sort.getSelectionModel().selectFirst();
    category.setId("browse-category");
    category.setPrefWidth(160);
    category.setMinWidth(92);
    category.setValue(ALL);
    search.textProperty().addListener((o, a, b) -> results());
    for (var combo : List.of(category, filter, sort))
      combo
          .valueProperty()
          .addListener(
              (o, a, b) -> {
                if (b != null) results();
              });
    list.setId("library-cards");
    list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    list.setFixedCellSize(76);
    cells(
        list,
        c -> {
          var title = text(c.label(), "entry-name");
          title.setMinWidth(0);
          var sub = text(c.category + "    ·    " + source(c), "muted");
          var body = new VBox(5, title, sub);
          body.setMinWidth(0);
          HBox.setHgrow(body, Priority.ALWAYS);
          var thumb = Artwork.frame(c, 78, 49);
          thumb.setMinWidth(78);
          thumb.setMaxWidth(78);
          var line = row(thumb, body);
          line.prefWidthProperty().bind(list.widthProperty().subtract(55));
          line.setMaxWidth(Region.USE_PREF_SIZE);
          if (c.watch) line.getChildren().add(Artwork.icon("bell", 15));
          if (c.favorite) line.getChildren().add(Artwork.icon("star", 15));
          return line;
        });
    list.getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (!updating) show(b);
            });

    gallery.setId("library-gallery");
    gallery.setFixedCellSize(174);
    gallery.setFocusTraversable(false);
    gallery.setSelectionModel(null);
    gallery
        .widthProperty()
        .addListener(
            (o, a, b) -> {
              int n = Math.max(1, (b.intValue() - 10) / 191);
              if (columns != n) {
                columns = n;
                regroup();
              }
            });
    gallery.setCellFactory(
        view ->
            new ListCell<>() {
              @Override
              protected void updateItem(List<Card> items, boolean blank) {
                super.updateItem(items, blank);
                if (getGraphic() instanceof HBox old)
                  for (Node n : old.getChildren())
                    if (n instanceof Button b) visibleTiles.remove((String) b.getUserData(), b);
                setText(null);
                setGraphic(null);
                if (blank || items == null) return;
                var strip = new HBox(11);
                strip.prefWidthProperty().bind(view.widthProperty().subtract(22));
                strip.setMaxWidth(Region.USE_PREF_SIZE);
                for (var c : items) strip.getChildren().add(tile(c));
                for (int i = items.size(); i < columns; i++) {
                  var gap = space();
                  gap.setPrefWidth(1);
                  strip.getChildren().add(gap);
                }
                setGraphic(strip);
              }
            });
    grid.setSelected(true);
    grid.setId("grid-view");
    icon(grid, "view-grid", "Grid view");
    var rows = new ToggleButton();
    rows.setId("journal-list-mode");
    icon(rows, "view-list", "List view");
    var views = new ToggleGroup();
    views.getToggles().addAll(grid, rows);
    views
        .selectedToggleProperty()
        .addListener(
            (o, a, b) -> {
              if (b == null) views.selectToggle(a);
              else {
                layoutViews();
                var i = list.getSelectionModel().getSelectedIndex();
                if (i >= 0) {
                  if (grid.isSelected()) gallery.scrollTo(i / columns);
                  else list.scrollTo(i);
                }
              }
            });
    icon(semantic, "waveform", "Search by sound or task in English or Russian");
    semantic.setOnAction(e -> results());
    icon(more, "dots-horizontal", "Saved searches and selection actions");
    var reset = button("Reset", this::resetView);
    reset.setId("clear-filters");
    var paste = styled(button("Paste links", this::paste), "gold");
    paste.setGraphic(Artwork.icon("plus", 16));
    var add = button("New find", this::newFind);
    add.setGraphic(Artwork.icon("bookmark-outline", 16));
    var heading =
        row(
            styled(section, "journal-title"),
            styled(total, "count"),
            space(),
            search,
            semantic,
            add,
            paste);
    search.setPrefWidth(290);
    search.setMaxWidth(490);
    heading.setPadding(new Insets(14, 0, 14, 0));
    var controls = row(category, filter, sort, reset, space(), grid, rows, more);
    var rail = scroll(categoryList);
    rail.setPrefWidth(189);
    rail.setMinWidth(189);
    rail.setMaxWidth(189);
    categoryList.setPadding(new Insets(5, 4, 6, 0));
    empty.setAlignment(Pos.CENTER);
    empty.setPadding(new Insets(20));
    catalog.getChildren().addAll(list, gallery, empty);
    VBox.setVgrow(catalog, Priority.ALWAYS);
    var center = new VBox(12, controls, catalog);
    center.setMinWidth(0);
    HBox.setHgrow(center, Priority.ALWAYS);
    details.setPadding(new Insets(16, 17, 23, 17));
    details.setMinWidth(0);
    styled(inspector, "inspector");
    inspector.setMinWidth(255);
    inspector.setMaxWidth(350);
    inspector.prefWidthProperty().bind(widthProperty().multiply(.25));
    var content = new HBox(14, rail, center, inspector);
    VBox.setVgrow(content, Priority.ALWAYS);
    content.setMinHeight(0);
    widthProperty()
        .addListener(
            (o, a, b) -> {
              display(rail, b.doubleValue() >= 1060);
              display(category, !rail.isVisible());
              display(more, b.doubleValue() >= 920);
              display(total, b.doubleValue() > 780);
              display(sort, b.doubleValue() >= 900);
              display(reset, b.doubleValue() >= 850);
            });
    return new VBox(heading, content);
  }

  private String source(Card c) {
    String host = c.facts.getOrDefault("domain", c.author);
    if (host.isBlank()) host = c.fetch.equals("local") ? "Local" : c.url;
    return host.replaceFirst("^www[.]", "");
  }

  private Button tile(Card c) {
    var b =
        styled(
            button("", () -> list.getSelectionModel().clearAndSelect(list.getItems().indexOf(c))),
            "find");
    var art = Artwork.frame(c, 168, 97);
    var title = text(c.label(), "entry-name");
    title.setMinWidth(0);
    var tag = text(c.category, "kind");
    tag.setMinWidth(Region.USE_PREF_SIZE);
    tag.setMaxWidth(126);
    tag.setStyle("-fx-text-fill:" + Artwork.tint(c.category) + ";");
    var sub = row(tag, text(source(c), "muted"));
    var body = new VBox(6, art, title, sub);
    body.setMinWidth(0);
    body.prefWidthProperty().bind(b.widthProperty().subtract(18));
    body.setMaxWidth(Region.USE_PREF_SIZE);
    b.setGraphic(body);
    b.setMinWidth(0);
    b.setPrefWidth(1);
    b.setMaxWidth(Double.MAX_VALUE);
    b.setAccessibleText(c.label() + " · " + c.category);
    b.setTooltip(new Tooltip(c.label() + "\n" + source(c)));
    HBox.setHgrow(b, Priority.ALWAYS);
    var badges = new HBox(5);
    if (c.favorite) badges.getChildren().add(Artwork.icon("star", 14));
    if (c.watch) badges.getChildren().add(Artwork.icon("bell", 14));
    if (!badges.getChildren().isEmpty()) {
      badges.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
      styled(badges, "badges");
      StackPane.setAlignment(badges, Pos.TOP_RIGHT);
      StackPane.setMargin(badges, new Insets(6));
      art.getChildren().add(badges);
    }
    b.setUserData(c.id);
    visibleTiles.put(c.id, b);
    selected(b, c.id.equals(selectedId));
    return b;
  }

  private void selected(Button b, boolean value) {
    if (b != null)
      b.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("current"), value);
  }

  public void openLibrary() {
    if (tabs.getSelectionModel().getSelectedIndex() != 0) tabs.getSelectionModel().select(0);
    else resetView();
  }

  private void newFind() throws IOException {
    var dialog = new Dialog<ButtonType>();
    dialog.initOwner(getScene().getWindow());
    dialog.setTitle("New find");
    dialog.setHeaderText("Add to My Library");
    var name = field("Name");
    var url = field("Public link (optional)");
    var note = new TextArea();
    note.setPromptText("Why save it?");
    note.setPrefRowCount(3);
    note.setWrapText(true);
    var kind = new ComboBox<String>();
    kind.getItems().add("Automatic");
    kind.getItems().addAll(category.getItems().stream().filter(k -> !ALL.equals(k)).toList());
    kind.getSelectionModel().selectFirst();
    var hint = wrap("Enter a name or a public link.");
    dialog.getDialogPane().setContent(column(name, url, kind, note, hint));
    var save = new ButtonType("Save find", ButtonBar.ButtonData.OK_DONE);
    dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
    var submit = dialog.getDialogPane().lookupButton(save);
    Runnable validate =
        () -> {
          String link = url.getText().strip();
          boolean invalid = !link.isEmpty() && (key(link).isEmpty() || sensitive(link));
          boolean existing = !link.isEmpty() && Library.index(db.view()).containsKey(key(link));
          submit.setDisable(invalid || existing || (link.isEmpty() && name.getText().isBlank()));
          hint.setText(
              invalid
                  ? "Use an HTTP or HTTPS link without credentials."
                  : existing
                      ? "Already saved. Search the library to edit this find."
                      : link.isEmpty()
                          ? "Enter a name to save a local find."
                          : "The original link will be saved.");
        };
    name.textProperty().addListener((o, a, b) -> validate.run());
    url.textProperty().addListener((o, a, b) -> validate.run());
    validate.run();
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != save) return;
    Card c = new Card();
    c.title = name.getText().strip();
    c.note = note.getText();
    c.url = url.getText().strip();
    if (c.url.isEmpty()) c.fetch = "local";
    else c.links.add(c.url);
    Catalog.classify(c);
    if (kind.getSelectionModel().getSelectedIndex() > 0) Catalog.setCategory(c, kind.getValue());
    if (!c.title.isEmpty() && !name.getText().isBlank()) c.facts.put("titleOrigin", "Manual");
    db.change(
        d -> {
          if (!c.url.isEmpty() && Library.index(d).containsKey(key(c.url)))
            throw new IllegalStateException();
          d.cards.put(c.id, c);
          if (d.autoEnrich && !d.paused && !c.url.isEmpty()) d.enrich = true;
        });
    selectedId = c.id;
    openLibrary();
    int i = list.getItems().indexOf(db.view().cards.get(c.id));
    if (i >= 0) {
      gallery.scrollTo(i / columns);
      list.scrollTo(i);
    }
    info.setText("Saved in " + c.category);
  }

  void resetView() {
    updating = true;
    search.clear();
    semantic.setSelected(false);
    category.setValue(ALL);
    filter.getSelectionModel().selectFirst();
    updating = false;
    results();
    gallery.scrollTo(0);
    list.scrollTo(0);
  }

  private void regroup() {
    var matches = list.getItems();
    var groups = new ArrayList<List<Card>>();
    for (int i = 0; i < matches.size(); i += columns)
      groups.add(List.copyOf(matches.subList(i, Math.min(i + columns, matches.size()))));
    gallery.getItems().setAll(groups);
  }

  private void layoutViews() {
    boolean any = !list.getItems().isEmpty();
    display(gallery, any && grid.isSelected());
    display(list, any && !grid.isSelected());
    display(empty, !any);
    display(inspector, any);
  }

  private void categories(Data d) {
    var counts = new LinkedHashMap<String, Integer>();
    counts.put(ALL, 0);
    Catalog.CATEGORIES.forEach(k -> counts.put(k, 0));
    for (Card c : d.cards.values()) {
      if (watching && !c.watch) continue;
      counts.merge(ALL, 1, Integer::sum);
      counts.merge(c.category, 1, Integer::sum);
    }
    String active = category.getValue();
    if (!counts.containsKey(active)) active = ALL;
    if (!category.getItems().equals(new ArrayList<>(counts.keySet())))
      category.getItems().setAll(counts.keySet());
    category.setValue(active);
    categoryList.getChildren().setAll(text("CATEGORIES", "eyebrow"));
    for (var pair : counts.entrySet()) {
      String k = pair.getKey();
      var label = new Label(k);
      label.setMinWidth(0);
      label.setTooltip(new Tooltip(k));
      var line =
          row(
              k.equals(ALL) ? Artwork.icon("view-grid-outline", 16) : Artwork.symbol(k, 16),
              label,
              space(),
              text(pair.getValue().toString(), "muted"));
      var b =
          styled(
              button(
                  "",
                  () -> {
                    resetView();
                    category.setValue(k);
                  }),
              "section-link");
      b.setGraphic(line);
      b.setAccessibleText(k + " " + pair.getValue());
      line.setPrefWidth(153);
      line.setMaxWidth(153);
      b.setMaxWidth(Double.MAX_VALUE);
      selected(b, k.equals(active));
      categoryList.getChildren().add(b);
    }
  }

  void results() {
    if (updating) return;
    updating = true;
    try {
      var snapshot = db.view();
      categories(snapshot);
      var matches = new ArrayList<Card>();
      boolean rank = semantic.isSelected() && !search.getText().isBlank();
      scores.clear();
      if (rank) model = new TaskSearch(snapshot.cards.values());
      var vector = TaskSearch.vector(search.getText());
      for (Card c : snapshot.cards.values()) {
        if (watching && !c.watch) continue;
        if (!ALL.equals(category.getValue()) && !c.category.equals(category.getValue())) continue;
        boolean ok =
            switch (filter.getValue()) {
              case "All statuses" -> true;
              case "Favorites" -> c.favorite;
              case "Installed" -> !c.installed.isBlank();
              default -> filter.getValue().equals(c.status);
            };
        if (!ok) continue;
        if (rank) scores.put(c.id, model.score(vector, c.id));
        if ((rank && scores.get(c.id).score() >= .32) || Catalog.matches(c, search.getText()))
          matches.add(c);
      }
      if (!"Oldest first".equals(sort.getValue())) Collections.reverse(matches);
      switch (sort.getValue()) {
        case "By name" -> matches.sort(
            Comparator.comparing(Card::label, String.CASE_INSENSITIVE_ORDER));
        case "Audio first" -> matches.sort(
            Comparator.comparingInt(
                c ->
                    switch (c.category) {
                      case "Other" -> 2;
                      case "Software" -> 1;
                      default -> 0;
                    }));
        case "Artwork first" -> matches.sort(Comparator.comparing(c -> c.artwork().isBlank()));
        default -> {}
      }
      if (rank)
        matches.sort(Comparator.comparingDouble((Card c) -> scores.get(c.id).score()).reversed());
      var current = snapshot.cards.get(selectedId);
      list.getItems().setAll(matches);
      int i = matches.indexOf(current);
      if (matches.isEmpty()) list.getSelectionModel().clearSelection();
      else list.getSelectionModel().clearAndSelect(Math.max(0, i));
      regroup();
      layoutViews();
      boolean first = snapshot.cards.isEmpty();
      boolean noneWatched = watching && snapshot.cards.values().stream().noneMatch(c -> c.watch);
      if (matches.isEmpty()) {
        empty
            .getChildren()
            .setAll(
                Artwork.icon(watching ? "bell-outline" : "magnify", 32),
                heading(
                    first
                        ? "Save your first find"
                        : noneWatched ? "Your watchlist is empty" : "No matching finds"),
                wrap(
                    first
                        ? "Paste one or more links to start your journal."
                        : noneWatched
                            ? "Choose Watch on any card to follow its updates."
                            : "Change the search or clear the filters to see your saved finds."),
                button(
                    first ? "Open import" : noneWatched ? "Browse library" : "Clear filters",
                    () -> {
                      if (first || noneWatched) tabs.getSelectionModel().select(first ? 1 : 0);
                      else resetView();
                    }));
      }
      section.setText(watching ? "Watchlist" : "My finds");
      total.setText(Integer.toString(matches.size()));
      info.setText(matches.size() + " shown    /    " + snapshot.cards.size() + " in library");
      show(list.getSelectionModel().getSelectedItem());
    } finally {
      updating = false;
    }
  }

  // A late cover changes just one row. Leave the other cells, inspector and import history alone.
  void artworkChanged(String id) {
    if ("Artwork first".equals(sort.getValue()) || !search.getText().isBlank()) {
      backgroundRefresh();
      return;
    }
    var replacement = db.view().cards.get(id);
    if (replacement == null) return;
    var items = list.getItems();
    for (int index = 0; index < items.size(); index++) {
      if (!id.equals(items.get(index).id)) continue;
      if (id.equals(selectedId) && details.isFocusWithin()) {
        backgroundRefresh();
        return;
      }
      updating = true;
      try {
        int group = index / columns;
        int start = group * columns;
        items.set(index, replacement);
        gallery
            .getItems()
            .set(group, List.copyOf(items.subList(start, Math.min(start + columns, items.size()))));
        if (id.equals(selectedId)) {
          double offset = inspector.getVvalue();
          show(replacement);
          inspector.setVvalue(offset);
        }
      } finally {
        updating = false;
      }
      return;
    }
  }

  void backgroundRefresh() {
    if (details.isFocusWithin()
        && getScene() != null
        && getScene().getFocusOwner() instanceof TextInputControl) {
      var control = getScene().getFocusOwner();
      if (control.getProperties().putIfAbsent("refresh-on-blur", true) == null) {
        control
            .focusedProperty()
            .addListener(
                (obs, a, b) -> {
                  if (!b)
                    Platform.runLater(
                        () -> {
                          if (control.getProperties().remove("refresh-on-blur") != null)
                            backgroundRefresh();
                        });
                });
      }
      return;
    }
    var selectedBatch = batches.getValue();
    double offset = inspector.getVvalue();
    String current = selectedId;
    refresh();
    if (current.equals(selectedId)) inspector.setVvalue(offset);
    if (selectedBatch != null && db.view().batches.containsKey(selectedBatch.id))
      batches.setValue(db.view().batches.get(selectedBatch.id));
  }

  private void changeCard(Card card, Consumer<Card> op, String message) throws IOException {
    db.change(
        d -> {
          Card c = d.cards.get(card.id);
          op.accept(c);
          c.edited = true;
        });
    refresh();
    info.setText(message);
  }

  private void assign(Card c, String value) throws IOException {
    if (ALL.equalsIgnoreCase(value) || "Custom…".equals(value))
      throw new IllegalArgumentException();
    changeCard(c, x -> Catalog.setCategory(x, value), "Category updated");
    info.setText("Filed in " + db.view().cards.get(c.id).category);
  }

  private String artStatus(Card c) {
    if (!c.customCover.isBlank()) return c.customImage.isBlank() ? "Custom file" : "Custom image";
    if (!c.cover.isBlank()) return "Page artwork";
    if ("offline".equals(c.fetch) || "local".equals(c.fetch)) return "Local entry";
    if (Discovery.queued(c)) {
      if (!db.view().enrich) return "Fetch paused";
      long at = Discovery.due(c);
      if (at > System.currentTimeMillis())
        return "Retry · "
            + java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)
                .withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(at));
      return "Artwork queued";
    }
    return "No page image";
  }

  private void changeCover(Card c) {
    var dialog = new Dialog<ButtonType>();
    dialog.initOwner(getScene().getWindow());
    dialog.setTitle("Change cover");
    dialog.setHeaderText("Choose artwork for this find");
    var link = field("https://…");
    link.setPrefColumnCount(36);
    var hint = wrap("Paste a direct image link. JPEG, PNG, WebP and GIF are supported.");
    var fromLink = styled(new Button("Use image link"), "gold");
    var fromFile = new Button("Choose file…");
    var restore = new Button("Use page artwork");
    restore.setDisable(c.customCover.isEmpty());
    var content =
        column(
            heading("Image URL"),
            link,
            hint,
            flow(fromLink, fromFile),
            new Separator(),
            wrap("Your custom cover stays in place until you switch back to page artwork."),
            restore);
    content.getStyleClass().add("journal");
    content.getStylesheets().addAll(getStylesheets());
    content.setPadding(new Insets(15));
    dialog.getDialogPane().setContent(content);
    dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
    fromLink.disableProperty().bind(link.textProperty().isEmpty());
    fromLink.setOnAction(e -> loadCustom(c, link.getText().strip(), null, dialog, content, hint));
    link.setOnAction(e -> fromLink.fire());
    fromFile.setOnAction(
        e -> {
          var files = new FileChooser();
          files
              .getExtensionFilters()
              .add(
                  new FileChooser.ExtensionFilter(
                      "Images", "*.png", "*.jpg", "*.jpeg", "*.webp", "*.gif"));
          File file = files.showOpenDialog(dialog.getDialogPane().getScene().getWindow());
          if (file != null) loadCustom(c, "", file.toPath(), dialog, content, hint);
        });
    restore.setOnAction(
        e ->
            run(
                () -> {
                  db.change(
                      d -> {
                        Card card = d.cards.get(c.id);
                        Discovery.override(card, "", "");
                        if (card.cover.isBlank()
                            && !card.url.isBlank()
                            && !"offline".equals(card.fetch)
                            && !"local".equals(card.fetch)) {
                          if ("OK".equals(card.fetch)) card.facts.put("cover", "Pending");
                          else card.fetch = "pending";
                          d.enrich = true;
                        }
                      });
                  dialog.close();
                  refresh();
                  info.setText("Page artwork selected");
                }));
    dialog.showAndWait();
  }

  private void loadCustom(
      Card c, String link, Path file, Dialog<ButtonType> dialog, VBox content, Label hint) {
    hint.setText("Loading image…");
    content.setDisable(true);
    Thread.startVirtualThread(
        () -> {
          try {
            String data;
            if (file == null) data = discovery.worker.customImage(link);
            else {
              if (Files.size(file) > 3_000_000) throw new IOException("too large");
              data = Covers.thumbnail(Files.readAllBytes(file));
            }
            String cover = data;
            Platform.runLater(
                () -> {
                  if (!dialog.isShowing()) return;
                  content.setDisable(false);
                  run(
                      () -> {
                        changeCard(
                            c, x -> Discovery.override(x, cover, link), "Custom cover saved");
                        dialog.close();
                      });
                });
          } catch (Exception ex) {
            Platform.runLater(
                () -> {
                  if (!dialog.isShowing()) return;
                  content.setDisable(false);
                  hint.setText(
                      "Cannot load this image. Use a public image URL or a file up to 3 MB (8"
                          + " megapixels).");
                });
          }
        });
  }

  void show(Card c) {
    var nodes = details.getChildren();
    nodes.clear();
    selected(visibleTiles.get(selectedId), false);
    selectedId = c == null ? "" : c.id;
    selected(visibleTiles.get(selectedId), true);
    inspector.setVvalue(0);
    if (c == null) {
      nodes.addAll(
          text("DETAILS", "eyebrow"),
          wrap("Select a find to view details, write notes or change its category."));
      return;
    }
    var title = styled(wrap(c.label()), "detail-title");
    var star =
        button(
            "",
            () ->
                changeCard(
                    c,
                    x -> x.favorite = !x.favorite,
                    c.favorite ? "Removed from favorites" : "Added to favorites"));
    icon(
        star,
        c.favorite ? "star" : "star-outline",
        c.favorite ? "Remove from favorites" : "Add to favorites");
    if (c.favorite) styled(star, "lit");
    var watch =
        button(
            c.watch ? "Watching" : "Watch",
            () ->
                changeCard(
                    c,
                    x -> {
                      x.watch = !x.watch;
                      x.rules.next = 0;
                    },
                    c.watch ? "Removed from watchlist" : "Added to watchlist"));
    watch.setId("toggle-watch");
    watch.setGraphic(Artwork.icon(c.watch ? "bell" : "bell-outline", 14));
    if (c.watch) styled(watch, "lit");
    var primary = styled(row(watch, star), "card-actions");
    primary.setSpacing(5);
    if (!c.url.isBlank()) {
      var visit = styled(button("Open", () -> open(c.url)), "gold");
      visit.setTooltip(new Tooltip("Open the original page"));
      primary.getChildren().addAll(space(), visit);
    }
    var art = Artwork.frame(c, 230, 134);
    var editCover = styled(button("", () -> changeCover(c)), "art-edit");
    editCover.setId("change-cover");
    icon(editCover, "image-edit-outline", "Change cover");
    StackPane.setAlignment(editCover, Pos.BOTTOM_RIGHT);
    StackPane.setMargin(editCover, new Insets(7));
    art.getChildren().add(editCover);
    nodes.addAll(
        art,
        title,
        text(source(c) + (c.version.isBlank() ? "" : "   ·   " + c.version), "muted"),
        primary);
    var artInfo = styled(text(artStatus(c), "muted"), "art-status");
    artInfo.setTooltip(new Tooltip(c.facts.getOrDefault("cover", c.fetch)));
    nodes.add(
        row(artInfo, space(), styled(button("Change cover", () -> changeCover(c)), "link-button")));
    if (scores.containsKey(c.id) && scores.get(c.id).score() > 0)
      nodes.add(wrap("Sound match · " + scores.get(c.id).reason()));
    else if (!search.getText().isBlank()) {
      String term = search.getText().toLowerCase(Locale.ROOT).strip();
      String reason =
          c.note.toLowerCase(Locale.ROOT).contains(term)
              ? "Notes"
              : c.title.toLowerCase(Locale.ROOT).contains(term)
                  ? "Title"
                  : c.tags.toLowerCase(Locale.ROOT).contains(term)
                      ? "Tags"
                      : "Metadata or related terms";
      nodes.add(wrap("Match · " + reason));
    }
    var choice = new ComboBox<String>();
    choice.setId("edit-category");
    var options = new LinkedHashSet<>(Catalog.CATEGORIES);
    for (var entry : db.view().cards.values()) options.add(entry.category);
    choice.getItems().addAll(options);
    choice.getItems().add("Custom…");
    choice.setValue(c.category);
    choice.setMaxWidth(Double.MAX_VALUE);
    choice.setOnAction(
        e ->
            run(
                () -> {
                  String value = choice.getValue();
                  if (value == null || value.equals(c.category)) return;
                  if ("Custom…".equals(value)) {
                    var dialog = new TextInputDialog();
                    dialog.initOwner(getScene().getWindow());
                    dialog.setHeaderText("Name your category");
                    dialog.setContentText("Up to 64 characters");
                    choice.setValue(c.category);
                    value = dialog.showAndWait().orElse("").strip();
                    if (value.isBlank()) return;
                  }
                  assign(c, value);
                }));
    var categoryHead = row(text("CATEGORY", "eyebrow"), space());
    if (Catalog.manual(c))
      categoryHead
          .getChildren()
          .add(styled(button("Use auto", () -> assign(c, null)), "link-button"));
    else categoryHead.getChildren().add(text("Auto", "muted"));
    nodes.addAll(categoryHead, choice);
    if (c.watch) nodes.add(watchEditor(c));

    var draft = drafts.getOrDefault(c.id, new Draft(c.title, c.note, c.tags, c.project));
    var name = field("Title");
    name.setText(draft.name());
    var note = new TextArea(draft.note());
    note.setWrapText(true);
    note.setPrefRowCount(3);
    note.setPromptText("What caught your ear?");
    var tags = field("Tags, sound, use cases");
    tags.setText(draft.tags());
    var project = field("Project");
    project.setText(draft.project());
    var save =
        styled(
            button(
                "Save notes",
                () -> {
                  db.change(
                      d -> {
                        var x = d.cards.get(c.id);
                        if (!name.getText().equals(c.title)) {
                          x.title = name.getText();
                          x.facts.put("titleOrigin", "Manual");
                        }
                        x.note = note.getText();
                        x.tags = tags.getText();
                        x.project = project.getText();
                        x.edited = true;
                        Catalog.classify(x);
                      });
                  drafts.remove(c.id);
                  refresh();
                  info.setText("Notes saved");
                }),
            "gold");
    save.setDisable(!drafts.containsKey(c.id));
    for (TextInputControl input : List.of(name, note, tags, project))
      input
          .textProperty()
          .addListener(
              (o, a, b) -> {
                drafts.put(
                    c.id,
                    new Draft(name.getText(), note.getText(), tags.getText(), project.getText()));
                save.setDisable(false);
              });
    nodes.addAll(row(text("NOTES", "eyebrow"), space(), save), note, tags);
    var state = new ComboBox<String>();
    state.getItems().setAll("Saved", "To try", "Tried", "Archived");
    state.setValue(c.status.isEmpty() ? "Saved" : c.status);
    state.setOnAction(
        e -> run(() -> changeCard(c, x -> x.status = state.getValue(), "Status saved")));
    var owned = new CheckBox("Owned");
    owned.setSelected(c.owned);
    owned.setOnAction(
        e -> run(() -> changeCard(c, x -> x.owned = owned.isSelected(), "Ownership saved")));
    nodes.addAll(row(state, owned), name, project);
    if (!c.installed.isBlank()) nodes.add(wrap("Installed · " + c.installed));
    if (!c.author.isBlank()) nodes.add(wrap(c.author));
    if (!c.description.isBlank()) nodes.add(wrap(c.description));
    if (!c.quote.isBlank()) nodes.add(wrap(c.quote));
    if (!c.customImage.isBlank()) nodes.add(wrap("Custom image · " + c.customImage));
    else if (!c.cover.isBlank() && !c.image.isBlank() && c.customCover.isBlank())
      nodes.add(wrap("Page image · " + c.image));
    for (String url : c.links) {
      var link = new Hyperlink(url);
      link.setWrapText(true);
      link.setOnAction(e -> open(url));
      nodes.add(link);
    }
    if (!c.demo.isBlank()) nodes.add(button("Demo", () -> open(c.demo)));

    var related = new VBox(8);
    related
        .getChildren()
        .add(
            wrap(
                "Ctrl-click entries in list view to group releases of the same product."
                    + " Each entry keeps its own links and notes."));
    related
        .getChildren()
        .add(
            button(
                "Group selected",
                () -> {
                  var ids =
                      list.getSelectionModel().getSelectedItems().stream().map(x -> x.id).toList();
                  if (ids.size() < 2) {
                    info.setText("Select at least two entries in list view");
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
            related.getChildren().add(button("Open release", () -> open(x.url)));
        }
      related
          .getChildren()
          .add(
              button(
                  "Remove from group",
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
                  wrap("Possible match · " + x.label()),
                  flow(
                      button(
                          "Group",
                          () -> {
                            db.change(d -> Products.link(d, List.of(c.id, x.id)));
                            refresh();
                          }),
                      button(
                          "Dismiss",
                          () -> {
                            db.change(d -> Products.ignore(d, c.id, x.id));
                            refresh();
                          }))));
    var groupPane =
        new TitledPane(
            "Related releases"
                + (alternatives.isEmpty() ? "" : " · " + alternatives.size() + " possible"),
            related);
    groupPane.setExpanded(false);
    nodes.add(groupPane);

    if (plugins != null) nodes.add(button("Link installed plugin…", () -> bindComponent(c)));
    nodes.add(
        button(
            "Attach manual…",
            () -> {
              var file = choose(false, "");
              if (file == null) return;
              var dialog = new Dialog<ButtonType>();
              dialog.initOwner(getScene().getWindow());
              var source = field("Source, publisher or URL");
              var version = field("Document version");
              var lang = field("Language");
              dialog.setHeaderText("Local PDF, HTML or Markdown file");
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
                      : " · missing file")));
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
    var more = new TitledPane("History & sources", log);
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
    input.setPromptText("Paste links from your browser, one per line");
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
                case "new" -> "New";
                case "duplicate" -> "Duplicate";
                case "existing" -> "Already saved";
                case "alias" -> "Same link";
                case "invalid" -> "Invalid URL";
                case "private" -> "Private";
                default -> r.state;
              };
          var card = db.view().cards.get(r.card);
          if (card == null && r.selected && "url".equals(r.kind)) {
            card = new Card();
            card.url = r.key;
            card.title = r.title;
            Catalog.classify(card);
          }
          var text =
              new Label(
                  state
                      + "   "
                      + (card == null ? "" : card.category + "   ·   ")
                      + (sensitive(r.raw) ? "[hidden]" : r.raw));
          text.maxWidthProperty().bind(preview.widthProperty().subtract(90));
          return row(check, text);
        });
    preview.setPlaceholder(
        wrap("Review the links here before saving. Your browser tabs will stay open."));
    VBox.setVgrow(preview, Priority.ALWAYS);
    Button commit =
        button(
            "Save selected",
            () -> {
              if (draft == null || draft.rows.stream().noneMatch(r -> r.selected)) {
                info.setText("Select at least one valid entry to save.");
                return;
              }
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
              tabs.getSelectionModel().select(0);
              info.setText(
                  "Reviewed "
                      + saved.rows.size()
                      + "  ·  Library total "
                      + db.view().cards.size()
                      + "  ·  See Import for details");
            });
    commit.setId("library-save");
    commit.getStyleClass().add("accent");
    batches.setMaxWidth(350);
    return column(
        heading("Add finds"),
        wrap("Paste links or choose a file. Review the selection before saving."),
        flow(
            workspace,
            button("Paste", this::paste),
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
                "Clear",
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
            button("Select all", () -> selectRows(true)),
            button("Deselect all", () -> selectRows(false))),
        new Separator(),
        flow(
            batches,
            button(
                "Export links",
                () -> {
                  if (batches.getValue() != null)
                    export("links.txt", lines(batches.getValue()).getBytes(UTF_8));
                }),
            button(
                "Export report",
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
                "Undo import",
                () -> {
                  if (batches.getValue() != null
                      && confirm("Undo this batch? More recent edits will be kept.")) {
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
        "Rows "
            + rows.size()
            + " · URLs "
            + rows.stream().filter(r -> !r.key.isBlank() && r.kind.equals("url")).count()
            + " · Selected "
            + rows.stream().filter(r -> r.selected).count()
            + " · Duplicates "
            + counts.getOrDefault("duplicate", 0L)
            + " · Saved "
            + counts.getOrDefault("existing", 0L)
            + " · Issues "
            + (counts.getOrDefault("invalid", 0L) + counts.getOrDefault("private", 0L)));
    domains.setText(
        "Domains " + hosts.size() + "   " + String.join("   ", hosts.stream().limit(6).toList()));
    domains.setTooltip(new Tooltip(String.join("\n", hosts)));
  }

  TitledPane watchEditor(Card c) {
    var r = c.rules;
    var versions = new CheckBox("Versions");
    versions.setSelected(r.versions);
    var prices = new CheckBox("Prices");
    prices.setSelected(r.prices);
    var discussions = new CheckBox("Discussions");
    discussions.setSelected(r.discussions);
    var currency = field("Currency");
    currency.setText(r.currency);
    var price = field("Price threshold");
    price.setText(r.threshold);
    var edition = field("Store edition");
    edition.setText(r.edition);
    var device = field("Device");
    device.setText(r.device);
    var revision = field("Revision");
    revision.setText(r.revision);
    var changes = field("Changelog URL");
    changes.setText(r.changes);
    var box =
        column(
            wrap("Daily check · " + c.facts.getOrDefault("watch", "Waiting")),
            flow(versions, prices, discussions),
            row(price, currency),
            edition,
            device,
            revision,
            changes,
            button(
                "Apply rules",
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
    if (!r.changes.isBlank()) box.getChildren().add(button("Changelog", () -> open(r.changes)));
    if (!r.observations.isEmpty()) {
      var o = r.observations.getLast();
      box.getChildren()
          .add(wrap(o.time() + " · " + o.version() + " " + o.price() + " " + o.currency()));
      if (!o.last().isBlank())
        box.getChildren().add(button("Latest visible comment", () -> open(o.last())));
    }
    if ("offline".equals(c.fetch))
      box.getChildren().setAll(wrap("Local entry. Online checks are disabled."));
    var panel = new TitledPane("Watch settings · " + c.history.size(), box);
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
              "Agent suggestion · "
                  + item.note
                  + " · "
                  + item.meta.get("tags")
                  + " · "
                  + item.meta.get("project"));
          tabs.getSelectionModel().select(1);
          return;
        }
      }
    info.setText("No new suggestions");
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
                  info.setText("Indexed components · " + components.size());
                });
          } catch (Exception e) {
            Platform.runLater(() -> info.setText("Index unavailable"));
          }
        });
  }

  void bindComponent(Card c) {
    var all = Installed.snapshot(plugins.getAllPlugins());
    var available = all.stream().filter(p -> !p.key().isEmpty() && p.active()).toList();
    if (available.isEmpty()) {
      info.setText("No supported components in the Plugins index");
      return;
    }
    var choice = new ChoiceDialog<>(available.getFirst(), available);
    choice.setHeaderText("Link a component to this find");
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
                          && !confirm("Move the link from another card?")) return;
                      db.change(d -> Installed.link(d, c.id, component, all));
                      refresh();
                    }));
  }

  void browser() {
    var state = new Label();
    tools.getChildren().addAll(new Separator(), heading("Vivaldi & Chromium"), state);
    try {
      var bridge =
          new Bridge(
              db,
              39147,
              () ->
                  Platform.runLater(
                      () -> {
                        backgroundRefresh();
                        info.setText(
                            "Received from browser · " + db.view().cards.size() + " finds");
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
      state.setText(bridge.paired() ? "Pairing code active" : "Waiting for connection");
      var code = new PasswordField();
      code.setPromptText("Pairing code for the extension");
      code.setEditable(false);
      tools
          .getChildren()
          .addAll(
              code,
              flow(
                  button(
                      "Create pairing code",
                      () -> {
                        code.setText(bridge.pair());
                        var clipboard = new ClipboardContent();
                        clipboard.putString(code.getText());
                        Clipboard.getSystemClipboard().setContent(clipboard);
                        code.requestFocus();
                        code.selectAll();
                        state.setText(
                            "Code copied. Paste it in the extension and choose Connect. The"
                                + " previous code is now inactive.");
                      }),
                  button(
                      "Revoke access",
                      () -> {
                        bridge.revoke();
                        code.clear();
                        state.setText("Disconnected");
                      }),
                  button("Refresh library", this::refresh)));
    } catch (IOException e) {
      state.setText("Port 39147 is busy. Check for another instance of OwlPlugX.");
    }
  }

  void backups() {
    tools.setPadding(new Insets(16));
    var automatic = new CheckBox("Fetch artwork and details for new public links");
    automatic.setSelected(db.view().autoEnrich);
    automatic.setOnAction(e -> run(() -> db.change(d -> d.autoEnrich = automatic.isSelected())));
    tools
        .getChildren()
        .addAll(
            heading("Artwork & metadata"),
            automatic,
            wrap(
                "Public pages are fetched without cookies."
                    + " Pausing takes effect after the current request."),
            flow(
                button(
                    "Find missing covers",
                    () -> {
                      db.change(Discovery::queueCovers);
                      long remaining =
                          db.view().cards.values().stream()
                              .filter(c -> "Pending".equals(c.facts.get("cover")))
                              .count();
                      info.setText(remaining + " public pages queued for artwork");
                    }),
                button(
                    "Resume",
                    () -> {
                      db.change(
                          d -> {
                            d.enrich = true;
                            d.paused = false;
                          });
                      info.setText("Fetching public pages");
                    }),
                button(
                    "Pause",
                    () -> {
                      db.change(
                          d -> {
                            d.enrich = false;
                            d.paused = true;
                          });
                      info.setText("Paused");
                    }),
                button(
                    "Retry errors",
                    () ->
                        db.change(
                            d -> {
                              d.cards.values().stream()
                                  .filter(
                                      c ->
                                          !c.url.isEmpty()
                                              && !c.fetch.equals("OK")
                                              && !c.fetch.equals("offline"))
                                  .forEach(
                                      c -> {
                                        Discovery.resetRetry(c);
                                        c.fetch = "pending";
                                      });
                              d.enrich = true;
                            })),
                button(
                    "Cancel queue",
                    () ->
                        db.change(
                            d -> {
                              Discovery.cancelCovers(d);
                              d.enrich = false;
                              d.cards.values().stream()
                                  .filter(c -> c.fetch.equals("pending"))
                                  .forEach(c -> c.fetch = "cancelled");
                            }))),
            heading("Backups"),
            wrap("Library profile  ·  " + db.root),
            flow(
                button(
                    "Save ZIP",
                    () -> {
                      var target = choose(true, "OwlPlugX.zip");
                      if (target != null) {
                        db.archive(target);
                        info.setText("Backup created");
                      }
                    }),
                button("JSON", () -> export("library-export.json", db.portable())),
                button("CSV", () -> export("library.csv", db.csv())),
                button(
                    "Restore",
                    () -> {
                      Path p = choose(false, "");
                      if (p != null
                          && confirm(
                              "Replace your library from a ZIP or JSON file?"
                                  + " A backup will be made first.")) {
                        db.restore(p);
                        refresh();
                        info.setText("Restored entries · " + db.view().cards.size());
                      }
                    })),
            wrap(
                "The last ten snapshots are kept in the backups folder."
                    + " Exports hide links that appear to contain secrets."),
            button(
                "Delete collection…",
                () -> {
                  if (confirm(
                      "Delete all cards and import history?" + " A backup will be made first.")) {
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
    var history = new ArrayList<>(db.view().batches.values());
    Collections.reverse(history);
    batches.getItems().setAll(history);
    batches.getSelectionModel().selectFirst();
    actions();
    results();
  }
}
