package com.owlplug.library;

import static com.owlplug.library.Library.*;

import java.math.BigDecimal;
import java.util.*;

/** A watch is scoped to one listing, edition and currency. Don't infer identity from a title. */
final class Watch {
  static class Rules {
    public boolean versions = true, prices, discussions;
    public String threshold = "",
        currency = "",
        edition = "",
        device = "",
        revision = "",
        changes = "";
    public long next;
    public List<Observation> observations = new ArrayList<>();
  }

  record Observation(
      String time,
      String source,
      String edition,
      String version,
      String currency,
      String price,
      String comments,
      String last) {}

  static String field(Card c, String name) {
    return c.facts.getOrDefault(name, "");
  }

  static boolean matches(Card c, Card current) {
    var r = c.rules;
    return key(c.url).equals(key(current.url))
        && (r.edition.isBlank() || field(current, "product").equalsIgnoreCase(r.edition))
        && (r.device.isBlank()
            || current.title.toLowerCase(Locale.ROOT).contains(r.device.toLowerCase(Locale.ROOT)))
        && (r.revision.isBlank()
            || current
                .title
                .toLowerCase(Locale.ROOT)
                .contains(r.revision.toLowerCase(Locale.ROOT)));
  }

  static void observe(Card c, Card fresh) {
    if (!matches(c, fresh)) {
      c.facts.put("watch", "Проверьте редакцию, модель и ревизию");
      return;
    }
    var r = c.rules;
    String version = fresh.version.isBlank() ? field(fresh, "versionHint") : fresh.version;
    var o =
        new Observation(
            now(),
            c.url,
            field(fresh, "product"),
            version,
            field(fresh, "currency"),
            field(fresh, "price"),
            field(fresh, "comments"),
            field(fresh, "last"));
    var old = r.observations.isEmpty() ? null : r.observations.getLast();
    c.facts.put("watch", o.time);
    if (old != null && o.edition.equals(old.edition)) {
      if (r.versions
          && !o.version.isEmpty()
          && !old.version.isEmpty()
          && !o.version.equals(old.version))
        c.history.add(
            "Версия по данным страницы · "
                + old.version
                + " → "
                + o.version
                + " · "
                + o.time
                + " · "
                + o.source);
      if (r.prices
          && !o.edition.isBlank()
          && !o.price.isBlank()
          && !o.currency.isBlank()
          && o.currency.equals(old.currency)
          && (r.currency.isBlank() || r.currency.equalsIgnoreCase(o.currency))) {
        try {
          var before = new BigDecimal(old.price);
          var after = new BigDecimal(o.price);
          if (before.compareTo(after) != 0
              && (r.threshold.isBlank() || after.compareTo(new BigDecimal(r.threshold)) <= 0))
            c.history.add(
                (before.compareTo(after) > 0 ? "Снижение цены" : "Новая цена")
                    + " · "
                    + o.price
                    + " "
                    + o.currency
                    + " · "
                    + o.time
                    + " · "
                    + o.source);
        } catch (NumberFormatException invalid) {
          c.facts.put("watch", "Нет числовой цены");
        }
      }
      if (r.discussions && !o.last.isBlank() && !old.last.isBlank() && !o.last.equals(old.last))
        c.history.add("Новая активность · " + o.time + " · " + o.last);
      if (o.price.equals(old.price)
          && o.currency.equals(old.currency)
          && o.version.equals(old.version)
          && o.comments.equals(old.comments)
          && o.last.equals(old.last)) return;
    }
    r.observations.add(o);
  }

  static void check(Library db, Card card) throws java.io.IOException {
    Card fresh = new Card();
    fresh.url = card.url;
    String error = "";
    try {
      PublicPages.metadata(fresh, PublicPages.fetch(card.url, null));
    } catch (Exception e) {
      error = Discovery.error(e);
    }
    final String problem = error;
    db.change(
        d -> {
          var c = d.cards.get(card.id);
          if (c == null || !c.watch || !c.url.equals(card.url)) return;
          c.rules.next = System.currentTimeMillis() + 86400000L;
          if (problem.isBlank()) observe(c, fresh);
          else c.facts.put("watch", problem);
        });
  }
}
