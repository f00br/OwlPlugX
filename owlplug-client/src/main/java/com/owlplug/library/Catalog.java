package com.owlplug.library;

import static com.owlplug.library.Library.*;

import java.net.*;
import java.util.*;
import java.util.regex.*;

/** Local hints are explicitly distinguished from verified product facts. */
final class Catalog {
  private static final Map<String, String> GROUPS = new LinkedHashMap<>();

  static {
    GROUPS.put("гранулярный granular granulation гранул", "granul|гранул");
    GROUPS.put("голос вокал vocal voice речь", "vocal|voice|голос|вокал|реч");
    GROUPS.put(
        "пэд пэды pad атмосфера ambient texture", "\\bpads?\\b|пэд|атмосфер|ambient|texture");
    GROUPS.put("синт synth синтезатор", "synth|синт(?!етич)|omnisphere|serum|wavetable");
    GROUPS.put("компрессор динамика dynamics compression compressor", "compress|компресс|динамик");
    GROUPS.put("реверберация пространство reverb", "reverb|реверб");
    GROUPS.put("звук дизайн sound design sfx", "sound design|sfx|foley|фоли");
    GROUPS.put("ритм ударные drums", "drum|percussion|ударн");
    GROUPS.put("семплы сэмплы samples", "sample|с[эе]мпл|loops|wav\\b");
    GROUPS.put("пресеты presets банки", "preset|soundbank|пресет|patches");
    GROUPS.put("гитара guitar", "guitar|гитар");
    GROUPS.put("пианино piano", "piano|пианино");
    GROUPS.put("Kontakt библиотека", "kontakt");
    GROUPS.put("эквалайзер EQ", "\\beq\\b|equaliz|эквалайз");
  }

  static String tags(String text) {
    List<String> matches = new ArrayList<>();
    GROUPS.forEach(
        (tag, regex) -> {
          if (Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
              .matcher(text)
              .find()) matches.add(tag);
        });
    return String.join(" · ", matches);
  }

  static boolean matches(Card c, String query) {
    String text = c.searchable();
    for (String word : query.toLowerCase(Locale.ROOT).split("\\s+")) {
      if (word.isBlank()
          || Set.of(
                  "в", "я", "для", "что", "сохранял", "из", "превращения", "to", "a", "into", "the")
              .contains(word)) continue;
      if (text.contains(word)) continue;
      if (!word.codePoints().allMatch(Character::isLetter)) return false;
      String hint = tags(word);
      if (hint.isBlank()
          || Arrays.stream(hint.toLowerCase(Locale.ROOT).split(" ")).noneMatch(text::contains))
        return false;
    }
    return true;
  }

  static String cleanTitle(String text) {
    return text.replaceAll(
            "(?i)\\b(incl\\.?\\s+)?(keygen|patched|cracked|crack|serial|retail|repack|unlocked|fix(?:ed)?\\s+only)\\b.*",
            "")
        .replaceAll(
            "(?i)\\s+(?:r2r|mocha|teamcubeadooby|tns|bobdule|sneakz|f4cg|tracer|flaret|flare|audiowarez|audioz)$",
            "")
        .strip();
  }

  static void classify(Card c) {
    if (c.url.isEmpty()) return;
    URI uri = URI.create(key(c.url));
    String path = uri.getPath(), host = uri.getHost();
    String type = "Страница";
    if ("audioz.download".equals(host)) {
      type =
          path.contains("/presets/")
              ? "Пресеты"
              : path.startsWith("/samples/") ? "Сэмплы и библиотеки" : "Софт";
      if (c.title.isEmpty()) {
        String slug =
            path.substring(path.lastIndexOf('/') + 1)
                .replaceFirst("^\\d+[-_]", "")
                .replaceFirst("^download[_-]", "")
                .replaceFirst("\\.html$", "")
                .replaceAll("[_-]+", " ");
        c.title = cleanTitle(slug);
        c.facts.put("titleOrigin", "URL · предположение");
      }
    } else if ("audiosex.pro".equals(host) || path.contains("/forum")) type = "Обсуждение";
    else if ("youtu.be".equals(host) || host.endsWith(".youtube.com") || host.equals("youtube.com"))
      type = "Видео";
    else if ("github.com".equals(host)) type = "GitHub";
    String hints = tags(c.title + " " + c.description + " " + c.quote);
    if (c.tags.isBlank()) c.tags = hints;
    if (c.category.isEmpty()) c.category = type;
    var version = Pattern.compile("(?i)\\bv\\d+(?:\\.\\d+)*\\b").matcher(c.title);
    if (version.find()) c.facts.put("versionHint", version.group());
    c.facts.put("domain", host);
  }
}
