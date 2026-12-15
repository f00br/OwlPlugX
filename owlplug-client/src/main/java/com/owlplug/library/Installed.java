package com.owlplug.library;

import static com.owlplug.library.Library.*;

import com.owlplug.plugin.model.Plugin;
import com.owlplug.plugin.model.PluginType;
import java.util.*;

/** Link snapshots of component identities. Never persist plugin paths or transient JPA IDs. */
final class Installed {
  record Component(
      String key,
      String name,
      String maker,
      String format,
      String version,
      boolean active,
      PluginType type) {
    public String toString() {
      return maker + " · " + name + " · " + format + " " + version + (active ? "" : " (inactive)");
    }
  }

  private static String value(String name) {
    return name == null ? "" : name.strip();
  }

  static Component identity(
      String name,
      String maker,
      Object format,
      String uid,
      String bundle,
      String version,
      boolean active) {
    return identity(name, maker, format, uid, bundle, version, active, null);
  }

  private static Component identity(
      String name,
      String maker,
      Object format,
      String uid,
      String bundle,
      String version,
      boolean active,
      PluginType type) {
    String stable = value(uid).isEmpty() || "0".equals(uid) ? value(bundle) : value(uid);
    String key =
        stable.isBlank() || format == null || value(maker).isBlank() || value(name).isBlank()
            ? ""
            : format + "|" + value(maker) + "|" + stable + "|" + value(name);
    return new Component(
        key, value(name), value(maker), Objects.toString(format, ""), value(version), active, type);
  }

  static List<Component> snapshot(Iterable<Plugin> index) {
    List<Component> list = new ArrayList<>();
    for (Plugin p : index) {
      boolean active = p.isScanComplete() && !p.isDisabled();
      if (p.getComponents().isEmpty())
        list.add(
            identity(
                p.getName(),
                p.getManufacturerName(),
                p.getFormat(),
                p.getUid(),
                p.getBundleId(),
                p.getVersion(),
                active,
                p.getType()));
      else
        for (var c : p.getComponents())
          list.add(
              identity(
                  c.getName(),
                  c.getManufacturerName(),
                  c.getPluginFormat(),
                  c.getUid(),
                  c.getBundleId(),
                  c.getVersion(),
                  active && c.isActive(),
                  c.getType()));
    }
    return list;
  }

  static void sync(Data data, List<Component> list, boolean create) {
    Map<String, Card> known = new HashMap<>();
    for (var c : data.cards.values()) {
      if (!c.components.isEmpty()) {
        c.installed = "";
        c.facts.keySet().removeIf(x -> x.startsWith("component:"));
        c.facts.put("scan", "Missing from last scan");
      }
      for (String key : c.components) known.put(key, c);
    }
    for (var p : list) {
      if (p.key.isEmpty() || !p.active) continue;
      var c = known.get(p.key);
      if (c == null && create) {
        c = new Card();
        c.title = p.name;
        c.author = p.maker;
        c.facts.put("sourceType", "Plugin");
        c.fetch = "local";
        c.components.add(p.key);
        data.cards.put(c.id, c);
        known.put(p.key, c);
      }
      if (c == null) continue;
      c.facts.put("scan", "OwlPlug index");
      c.facts.put("component:" + p.key, p.version);
      String detail = p.format + " " + (p.version.isBlank() ? "unknown version" : p.version);
      if (!c.installed.isBlank()) c.installed += " · ";
      c.installed += detail;
      if (c.url.isEmpty() && c.components.size() == 1) {
        c.version = p.version;
        if ("Plugin".equals(c.facts.get("sourceType"))) {
          if (p.type != null) c.facts.put("pluginType", p.type.getText());
          Catalog.classify(c);
        }
      }
    }
  }

  static void link(Data d, String id, Component component, List<Component> snapshot) {
    if (component.key.isEmpty()) throw new IllegalArgumentException("Unstable component");
    for (Card c : d.cards.values())
      if (!c.id.equals(id) && c.components.remove(component.key)) {
        c.installed = "";
        c.facts.remove("component:" + component.key);
      }
    var c = d.cards.get(id);
    c.components.add(component.key);
    c.edited = true;
    sync(d, snapshot, false);
  }
}
