package com.owlplug.library;

import static com.owlplug.library.Library.*;

import java.util.*;

final class Products {
  static String candidate(Card c) {
    String label = c.facts.getOrDefault("product", c.title);
    return label
        .toLowerCase(Locale.ROOT)
        .split("\\bv(?:ersion\\s*)?\\d")[0]
        .replaceAll("[^\\p{L}\\d]+", " ")
        .strip();
  }

  static List<Card> suggestions(Data d, Card c) {
    String title = candidate(c);
    if (title.length() < 6) return List.of();
    return d.cards.values().stream()
        .filter(
            x ->
                !c.id.equals(x.id)
                    && !c.ignored.contains(x.id)
                    && (c.product.isEmpty() || !c.product.equals(x.product))
                    && candidate(x).equals(title))
        .limit(5)
        .toList();
  }

  static void link(Data d, List<String> ids) {
    if (ids.size() < 2) throw new IllegalArgumentException("Select two or more");
    Set<String> groups = new HashSet<>();
    for (String id : ids) {
      String group = d.cards.get(id).product;
      if (!group.isBlank()) groups.add(group);
    }
    if (groups.size() > 1) throw new IllegalArgumentException("Separate existing products first");
    String group = groups.isEmpty() ? id() : groups.iterator().next();
    for (String id : ids) {
      var c = d.cards.get(id);
      c.product = group;
      c.edited = true;
    }
  }

  static void separate(Data d, String id) {
    var c = d.cards.get(id);
    String group = c.product;
    c.product = "";
    if (group.isBlank()) return;
    var left = d.cards.values().stream().filter(x -> x.product.equals(group)).toList();
    if (left.size() == 1) left.getFirst().product = "";
  }

  static void ignore(Data d, String a, String b) {
    d.cards.get(a).ignored.add(b);
    d.cards.get(b).ignored.add(a);
  }
}
