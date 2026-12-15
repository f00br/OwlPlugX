package com.owlplug.library;

import static com.owlplug.library.Library.Card;
import static com.owlplug.library.Library.key;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Local hints are explicitly distinguished from verified product facts. */
final class Catalog {
  private static final String EFFECTS = "Effects";
  private static final String SYNTHS = "Synths";
  private static final String SAMPLES = "Sample libraries";
  private static final String PRESETS = "Preset packs";
  private static final String FIRMWARE = "FM1 firmware";
  private static final String REAPER = "REAPER tools";
  private static final String SOFTWARE = "Software";
  private static final String OTHER = "Other";
  static final List<String> CATEGORIES =
      List.of(EFFECTS, SYNTHS, SAMPLES, PRESETS, FIRMWARE, REAPER, SOFTWARE, OTHER);

  private record Hint(String label, String legacy, Pattern regex) {
    Hint(String label, String legacy, String regex) {
      this(
          label,
          legacy,
          Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS | Pattern.CASE_INSENSITIVE));
    }

    boolean found(String text) {
      return regex.matcher(text).find();
    }
  }

  // Keep multilingual terms for offline queries. Only the label is inserted in a new card.
  private static final List<Hint> HINTS =
      List.of(
          new Hint("Granular", "гранулярный granular granulation гранул", "granul|гранул"),
          new Hint("Vocals", "голос вокал vocal voice речь", "vocal|voice|голос|вокал|реч"),
          new Hint(
              "Pads",
              "пэд пэды pad атмосфера ambient texture",
              "\\bpads?\\b|пэд|атмосфер|ambient|texture"),
          new Hint(
              "Synth", "синт synth синтезатор", "synth|синт(?!етич)|omnisphere|serum|wavetable"),
          new Hint(
              "Dynamics",
              "компрессор динамика dynamics compression compressor",
              "compress|компресс|динамик|dynamics"),
          new Hint("Reverb", "реверберация пространство reverb", "reverb|реверб"),
          new Hint("Sound design", "звук дизайн sound design sfx", "sound design|sfx|foley|фоли"),
          new Hint("Drums", "ритм ударные drums", "drum|percussion|ударн"),
          new Hint("Samples", "семплы сэмплы samples", "sample|с[эе]мпл|loops|wav\\b"),
          new Hint("Presets", "пресеты presets банки", "preset|soundbank|пресет|patches"),
          new Hint("Guitar", "гитара guitar", "guitar|гитар"),
          new Hint("Piano", "пианино piano", "piano|пианино"),
          new Hint("Kontakt", "Kontakt библиотека", "kontakt"),
          new Hint("EQ", "эквалайзер EQ", "\\beq\\b|equali[sz]|эквалайз"));

  static String tags(String text) {
    return String.join(" · ", HINTS.stream().filter(h -> h.found(text)).map(Hint::label).toList());
  }

  static boolean matches(Card c, String query) {
    String text = c.searchable();
    for (String word : query.toLowerCase(Locale.ROOT).split("\\s+")) {
      if (word.isBlank()
          || Set.of(
                  "в", "я", "для", "что", "сохранял", "из", "превращения", "to", "a", "into", "the")
              .contains(word)) continue;
      if (text.contains(word)) continue;
      if (!word.codePoints().allMatch(Character::isLetter)
          || HINTS.stream().noneMatch(h -> h.found(word) && h.found(text))) return false;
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

  private static Pattern terms(String terms) {
    return Pattern.compile("(?U)\\b(?:" + terms + ")\\b");
  }

  private static final Pattern MODEL = terms("fm ?1");
  private static final Pattern UPDATE = terms("firmware|firmwares|fw|os update|прошивк\\p{L}*");
  private static final Pattern TOOLS =
      terms(
          "rea ?scripts?|rea ?pack|rea ?imgui|jsfx|sws"
              + " extension|reaper\\w*scripts?|reaper\\w*tools?|reaper extensions?|reaper"
              + " plugins?|reaper actions?|reaper themes?|reaper lua|for reaper|для reaper");
  private static final Pattern PACK =
      terms(
          "presets?|patches|patch bank|sound ?banks?|soundsets?|sound ?packs?|expansions?|"
              + "tone ?x captures|tone ?x nam|банк(?:и)? звуков|пресет\\p{L}*");
  private static final Pattern LIBRARY =
      terms(
          "samples|sample (?:packs?|libraries|library|kits?)|loops|loop packs?|one shots?|drum"
              + " kits?|multisamples|impulse responses?|ir packs?|field recordings?|sfx|wav|midi"
              + " packs?|с[эе]мпл\\p{L}*|лупы|импульсы");
  private static final Pattern SAMPLER = terms("kontakt|soundbox|sf2|sfz|nki|multiformat");
  private static final Pattern FX =
      terms(
          "effects?|fx|efx|reverbs?|compressors?|compression|dynamics|limiters?|gates?|clipper|"
              + "delay|flanger|phaser|chorus|looper|distortion|saturation|overdrive|resonator|equaliz\\w*|eq|amp"
              + " sim\\w*|mastering|audio processor|signal processors?|tape"
              + " emulation|harmonization|"
              + "эффект\\p{L}*|компрессор\\p{L}*|реверб\\p{L}*|эквалайзер\\p{L}*");
  private static final Pattern INSTRUMENT =
      terms(
          "synths?|synthesi[zs]ers?|vst[23]?i|virtual instruments?|playable instruments?|"
              + "piano|drum machine|oscillators?|wavetable|analog synth|синт\\p{L}*");
  private static final Pattern ENGINE =
      terms("serum|diva|omnisphere|pigments|massive x|absynth|synplant|vital|surge xt");
  private static final Pattern APP =
      terms(
          "utility|utilities|apps?|application|editor|converter|workstation|sequencer|audio"
              + " router|virtual mixer|audio recorder|audio player|standalone tool|script"
              + " for|plugin host|программ\\p{L}*|утилит\\p{L}*");
  private static final Pattern REAPER_TOOL = terms("lua|scripts?|tools?|extensions?|sws");
  private static final Pattern TOOL_DESCRIPTION =
      terms("piece of software|tool for|script for|randomi[zs]es");
  private static final Pattern PLATFORM =
      terms("daws?|standalone|emulator|software|program|digital audio workstation");
  private static final Pattern VOICE =
      terms(
          "synthesi[zs]ers?|playable instruments?|virtual instruments?|drum machine|polyphonic"
              + " instrument|granular sampler|original instrument|granular"
              + " synthesis|piano|oscillator|синтезатор\\p{L}*");
  private static final Pattern VISUAL =
      terms(
          "image (?:\\w+ ){0,4}presets?|lightroom|photoshop|after effects|unreal engine|blender"
              + " plugin|comfyui");
  private static final Pattern PLUGIN = terms("plug ?ins?|vst[23]?|aax|lv2|плагин\\p{L}*");

  private static String normalize(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
  }

  // Strong hints in the name/path take precedence over lists of included content in descriptions.
  // Never use a browser workspace, query parameters, personal notes or the previous category.
  private static String suggest(Card c, String host, String path) {
    if ("Plugin".equals(c.facts.get("sourceType")) && c.url.isEmpty()) {
      if ("instrument".equals(c.facts.get("pluginType"))) return SYNTHS;
      if ("effect".equals(c.facts.get("pluginType"))) return EFFECTS;
    }
    String title = normalize(c.title + " " + c.facts.getOrDefault("product", ""));
    String name = title + " " + normalize(path);
    String summary =
        normalize(
            c.description.substring(0, Math.min(420, c.description.length())) + " " + c.quote);
    String combined = name + " " + summary;
    if (MODEL.matcher(combined).find() && UPDATE.matcher(combined).find()) return FIRMWARE;
    if (TOOLS.matcher(combined).find()
        || host.equals("reapack.com")
        || host.equals("stash.reaper.fm")
        || host.equals("www.sws-extension.org")
        || (name.contains("reaper") && REAPER_TOOL.matcher(combined).find())) return REAPER;
    if (VISUAL.matcher(name).find()
        || (name.contains("presets") && name.contains("models") && !ENGINE.matcher(name).find()))
      return host.equals("github.com") ? SOFTWARE : OTHER;
    if (PACK.matcher(title).find() || (ENGINE.matcher(name).find() && name.contains("library for")))
      return PRESETS;
    if (PACK.matcher(name).find() && !VOICE.matcher(title).find()) return PRESETS;
    if (LIBRARY.matcher(name).find()) return SAMPLES;
    if (SAMPLER.matcher(name).find() && !title.matches("(native instruments )?kontakt( [0-9]+)*"))
      return SAMPLES;
    if (APP.matcher(name).find() || host.equals("reaper.fm") || host.equals("www.reaper.fm"))
      return SOFTWARE;
    if (FX.matcher(name).find()) return EFFECTS;
    if (TOOL_DESCRIPTION.matcher(summary).find()
        || name.contains("standalone") && !INSTRUMENT.matcher(title).find()) return SOFTWARE;
    if (INSTRUMENT.matcher(name).find()
        || ENGINE.matcher(name).find()
        || title.matches("(native instruments )?kontakt( [0-9]+)*")) return SYNTHS;
    if (VOICE.matcher(summary).find()) return SYNTHS;
    if (FX.matcher(summary).find()) return EFFECTS;
    if (APP.matcher(summary).find()) return SOFTWARE;
    if (PLUGIN.matcher(combined).find()) return EFFECTS;
    if (PACK.matcher(summary).find()) return PRESETS;
    if (LIBRARY.matcher(summary).find()) return SAMPLES;
    if (INSTRUMENT.matcher(summary).find()) return SYNTHS;
    if (host.equals("github.com") || PLATFORM.matcher(name).find() || !c.components.isEmpty())
      return SOFTWARE;
    return OTHER;
  }

  static boolean manual(Card c) {
    return "Manual".equals(c.facts.get("categorySource"));
  }

  static void setCategory(Card c, String value) {
    if (value == null || value.isBlank()) {
      c.facts.remove("categorySource");
      classify(c);
    } else {
      String label = value.strip();
      if (label.codePointCount(0, label.length()) > 64
          || label.codePoints().anyMatch(Character::isISOControl))
        throw new IllegalArgumentException("Use up to 64 characters for a category");
      c.category = label;
      c.facts.put("categorySource", "Manual");
    }
    c.edited = true;
  }

  static void classify(Card c) {
    URI uri = URI.create(c.url.isBlank() ? "" : key(c.url));
    String path = uri.getPath();
    String host = Objects.toString(uri.getHost(), "");
    if ("audioz.download".equals(host) && c.title.isBlank()) {
      String slug =
          path.substring(path.lastIndexOf('/') + 1)
              .replaceFirst("^\\d+[-_]", "")
              .replaceFirst("^download[_-]", "")
              .replaceFirst("\\.html$", "")
              .replaceAll("[_-]+", " ");
      c.title = cleanTitle(slug);
      c.facts.put("titleOrigin", "URL hint");
    }
    if (!host.isEmpty()) c.facts.put("domain", host);
    if (c.tags.isBlank() && !c.edited) c.tags = tags(c.title + " " + c.description + " " + c.quote);
    if (!manual(c)) {
      c.category = suggest(c, host, path);
      c.facts.put("categorySource", "Automatic");
    }
    var version = Pattern.compile("(?i)\\bv\\d+(?:\\.\\d+)*\\b").matcher(c.title);
    if (version.find()) c.facts.put("versionHint", version.group());
  }

  private static final Map<String, String> SOURCE_TYPES =
      Map.ofEntries(
          Map.entry("Страница", "Page"),
          Map.entry("Обсуждение", "Discussion"),
          Map.entry("Видео", "Video"),
          Map.entry("GitHub", "GitHub"),
          Map.entry("Markdown", "Markdown"),
          Map.entry("Плагин", "Plugin"),
          Map.entry("Музыка", "Music"),
          Map.entry("Социальные сети", "Social media"),
          Map.entry("Рабочие сервисы", "Work services"),
          Map.entry("Графика и модели", "Graphics and models"),
          Map.entry("Хостинг и домены", "Hosting and domains"),
          Map.entry("Локальные инструменты", "Local tools"));

  /**
   * Upgrade legacy generated labels once. Custom names, handwritten tags and annotations survive.
   */
  static boolean reclassify(Card c) {
    if (manual(c) || "Automatic".equals(c.facts.get("categorySource"))) return false;
    String previous = c.category;
    if (SOURCE_TYPES.containsKey(previous)) c.facts.put("sourceType", SOURCE_TYPES.get(previous));
    else if (!previous.isBlank()
        && !Set.of("Пресеты", "Сэмплы и библиотеки", "Софт").contains(previous))
      c.facts.put("categorySource", "Manual");
    c.facts.replace("titleOrigin", "URL · предположение", "URL hint");
    c.facts.replace("titleOrigin", "Из адреса · локально", "Local URL");
    c.facts.replace("titleOrigin", "Заголовок страницы", "Page title");
    c.facts.replace("scan", "По индексу OwlPlug", "OwlPlug index");
    if (!c.components.isEmpty())
      c.installed = c.installed.replace("версия неизвестна", "unknown version");
    c.facts.replace("scan", "Не подтверждено последним сканированием", "Missing from last scan");
    c.facts.replace("cover", "Недоступна", "Unavailable");
    c.facts.replace(
        "watch", "Проверьте редакцию, модель и ревизию", "Check edition, model and revision");
    c.facts.replace("watch", "Нет числовой цены", "No numeric price");
    if (!c.edited && !c.facts.containsKey("tags") && !c.tags.isBlank()) {
      List<String> parts = Arrays.asList(c.tags.split(" · ", -1));
      var known = HINTS.stream().filter(h -> parts.contains(h.legacy())).toList();
      if (parts.equals(known.stream().map(Hint::legacy).toList()))
        c.tags = String.join(" · ", known.stream().map(Hint::label).toList());
    }
    classify(c);
    return true;
  }
}
