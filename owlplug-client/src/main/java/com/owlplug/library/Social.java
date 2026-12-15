package com.owlplug.library;

import static com.owlplug.library.Library.*;
import static com.owlplug.library.PublicPages.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.jna.platform.win32.Crypt32Util;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Per-profile credentials, kept out of exportable sources, posted only to fixed API endpoints. */
final class Social {
  static String profile(String provider, String name) throws IOException {
    String handle =
        name.strip()
            .replaceFirst("(?i)^https://(www\\.)?(instagram\\.com|x\\.com|twitter\\.com)/", "")
            .replaceFirst("^@", "")
            .replaceFirst("/$", "");
    if (!handle.matches("[a-zA-Z0-9_.]{1,30}") || handle.equals(".") || handle.equals(".."))
      throw new IOException("Invalid handle");
    return (provider.equals("Instagram") ? "https://www.instagram.com/" : "https://x.com/")
        + handle;
  }

  static Path secret(Library db, String profile) throws IOException {
    return db.root
        .resolveSibling("connections")
        .resolve(digest(profile.getBytes(UTF_8)) + ".dpapi");
  }

  static void configure(Library db, String profile, String token, String account)
      throws IOException {
    if (!System.getProperty("os.name").startsWith("Windows")
        || !token.matches("[\\x21-\\x7e]{10,4096}")
        || (profile.startsWith("https://www.instagram.com/") && !account.matches("\\d{1,30}")))
      throw new IOException();
    Path p = secret(db, profile);
    Files.createDirectories(p.getParent());
    byte[] clear = JSON.writeValueAsBytes(Map.of("token", token, "account", account));
    try {
      atomic(p, Crypt32Util.cryptProtectData(clear));
    } finally {
      Arrays.fill(clear, (byte) 0);
    }
  }

  static byte[] get(String endpoint, String token) throws IOException {
    var p = request(endpoint, null, false, token);
    if (p.status() != 200) throw new IOException("HTTP " + p.status());
    return p.body();
  }

  static List<News> fetch(Library db, String url) throws IOException {
    boolean ig = url.startsWith("https://www.instagram.com/");
    if (!profile(ig ? "Instagram" : "X", url).equals(url)) throw new IOException();
    var file = secret(db, url);
    if (!Files.isRegularFile(file)) throw new IOException("Missing credential");
    byte[] clear = Crypt32Util.cryptUnprotectData(Files.readAllBytes(file));
    try {
      var credentials = JSON.readTree(clear);
      String token = credentials.path("token").asText();
      String name = url.substring(url.lastIndexOf('/') + 1);
      if (ig) {
        String query =
            URLEncoder.encode(
                "business_discovery.username("
                    + name
                    + "){media.limit(20){caption,permalink,timestamp}}",
                UTF_8);
        return parse(
            url,
            get(
                "https://graph.facebook.com/v27.0/"
                    + credentials.path("account").asText()
                    + "?fields="
                    + query,
                token));
      }
      String id =
          JSON.readTree(get("https://api.x.com/2/users/by/username/" + name, token))
              .path("data")
              .path("id")
              .asText();
      if (!id.matches("\\d{1,25}")) throw new IOException();
      return parse(
          url,
          get(
              "https://api.x.com/2/users/" + id + "/tweets?max_results=20&tweet.fields=created_at",
              token));
    } finally {
      Arrays.fill(clear, (byte) 0);
    }
  }

  static List<News> parse(String profile, byte[] bytes) throws IOException {
    boolean ig = profile.startsWith("https://www.instagram.com/");
    var tree = JSON.readTree(bytes);
    List<News> out = new ArrayList<>();
    for (var post : (ig ? tree.path("business_discovery").path("media") : tree).path("data")) {
      var n = new News();
      String id = post.path("id").asText();
      if (!ig && !id.matches("\\d+")) continue;
      n.url = ig ? publicLink(post.path("permalink").asText()) : profile + "/status/" + id;
      if (ig && !n.url.startsWith("https://www.instagram.com/")) continue;
      n.title = excerpt(post.path(ig ? "caption" : "text").asText());
      n.date = post.path(ig ? "timestamp" : "created_at").asText();
      n.source = profile;
      n.author = profile.substring(profile.lastIndexOf('/') + 1);
      if (!n.title.isBlank()) out.add(n);
    }
    return out;
  }
}
