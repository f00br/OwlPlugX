package com.owlplug.library;

import java.util.*;
import java.util.stream.*;

/** Small, offline bilingual vector space. IDF weights are fitted to this library. */
final class TaskSearch {
  static final String[][] TOPICS = {
    {
      "Granular processing",
      "grain granular granulation granulator grains microsound гранул зерн микро"
    },
    {
      "Voice and vocals",
      "voice vocal vocals speech pitch formant singing голос вокал реч формант пени"
    },
    {
      "Pads and textures",
      "pad pads drone drones ambient texture textures soundscape atmospheric evolving пэд пэды"
          + " атмосфер дрон текстур эмбиент"
    },
    {
      "Reverb",
      "space spatial hall room impulse reverb reverberation verb помещение пространств реверб зал"
          + " импульс"
    },
    {
      "Synthesis",
      "synth synths synthesizer synthesiser wavetable oscillator additive modular синт осциллятор"
          + " модульн волнов"
    },
    {
      "Dynamics",
      "compressor compression dynamics transient sidechain detector limiter ducking компресс"
          + " динамик сайдчейн детектор лимитер"
    },
    {
      "Distortion and saturation",
      "saturation distortion drive tape analog warmth fuzz overdrive сатурац перегруз искажен лент"
          + " теплот"
    },
    {
      "Equalization",
      "resonance filter eq equalizer spectral frequency tone резонанс фильтр эквалайз спектр частот"
    },
    {
      "Drums and rhythm", "drum drums percussion beats kick snare rhythm ударн барабан ритм перкусс"
    },
    {
      "Samples and loops",
      "samples sampler loops loop kontakt stems multisample сэмп семпл петл луп библиотек"
    },
    {
      "Sound design",
      "morph transform sound design foley sfx soundfx cinematic саунддизайн дизайн шум эффект кино"
    },
    {
      "Modulation and delay", "modulation delay chorus echo flanger phaser модуляц задержк эх хорус"
    },
    {"Stereo", "width stereo imaging panning spatial binaural стерео ширин панорам бинаурал"},
    {"Guitar", "guitar acoustic pedal amp cabinet гитар акустическ кабинет педал"},
    {"Piano and keys", "piano keys keyboard organ пианино фортепиано клавиш орган"},
    {"Restoration", "denoise dehum declick restoration clean repair шумоподавлен реставрац очистк"}
  };
  private final Map<String, double[]> vectors = new HashMap<>();
  private final double[] weights = new double[TOPICS.length];
  private static final Map<String, Integer> vocabulary = new HashMap<>();

  static {
    for (int i = 0; i < TOPICS.length; i++)
      for (String term : TOPICS[i][1].split(" ")) vocabulary.put(term, i);
  }

  static double[] vector(String text) {
    double[] v = new double[TOPICS.length];
    for (String token : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
      Integer i = vocabulary.get(token);
      if (i == null && !token.isEmpty() && token.charAt(0) > 127) {
        for (int end = token.length() - 1; end >= 3 && i == null; end--)
          i = vocabulary.get(token.substring(0, end));
      }
      if (i != null) v[i] = 1;
    }
    return v;
  }

  TaskSearch(Collection<Library.Card> cards) {
    for (var c : cards) {
      double[] v =
          vector(String.join(" ", c.title, c.note, c.tags, c.quote, c.description, c.category));
      vectors.put(c.id, v);
      for (int i = 0; i < v.length; i++) weights[i] += v[i];
    }
    for (int i = 0; i < weights.length; i++)
      weights[i] = 1 + Math.log((1.0 + cards.size()) / (1 + weights[i]));
  }

  record Hit(double score, String reason) {}

  Hit score(double[] q, String id) {
    var c = vectors.get(id);
    double normQ = 0, normC = 0, dot = 0;
    List<String> reasons = new ArrayList<>();
    for (int i = 0; i < q.length; i++) {
      double w = weights[i];
      normQ += q[i] * w;
      normC += c[i] * w;
      if (q[i] * c[i] > 0) {
        dot += w;
        reasons.add(TOPICS[i][0]);
      }
    }
    return new Hit(dot == 0 ? 0 : dot / Math.sqrt(normQ * normC), String.join(" · ", reasons));
  }
}
