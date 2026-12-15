package com.owlplug.library;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;

class LibrarySocialTest {
  @Test
  void responseContracts() throws Exception {
    String x = Social.profile("X", "@example");
    assertEquals(
        "https://x.com/example/status/123",
        Social.parse(
                x,
                """
      {"data":[{"id":"123","text":"Synth review","created_at":"2025-01-01"}]}
      """
                    .getBytes(UTF_8))
            .getFirst()
            .url);
    String ig = Social.profile("Instagram", "https://www.instagram.com/example/");
    assertEquals(
        1,
        Social.parse(
                ig,
                """
      {"business_discovery":{"media":{"data":[{"caption":"New demo","permalink":"https://www.instagram.com/p/example/"}]}}}
      """
                    .getBytes(UTF_8))
            .size());
    assertThrows(IOException.class, () -> Social.profile("X", "https://example.org/post"));
    assertThrows(IOException.class, () -> Social.get("https://example.org/", "fictional"));
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  void separateSecret(@TempDir Path dir) throws Exception {
    var db = new Library(dir.resolve("data"));
    String profile = Social.profile("X", "example");
    Social.configure(db, profile, "fictional-test-value", "");
    assertFalse(
        new String(Files.readAllBytes(Social.secret(db, profile)), UTF_8)
            .contains("fictional-test-value"));
    assertFalse(new String(db.portable(), UTF_8).contains("fictional-test-value"));
  }
}
