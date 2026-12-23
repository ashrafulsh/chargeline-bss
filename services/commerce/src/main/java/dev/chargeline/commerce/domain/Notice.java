package dev.chargeline.commerce.domain;

import dev.chargeline.platform.core.Uuid7;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

public record Notice(UUID id, String body, Instant createdAt) {

  private static final int MAX_CHARACTERS = 280;

  public static Notice write(String body, Instant now) {
    if (body == null || body.trim().isEmpty()) {
      throw new NoticeRefused("body.empty", "A notice needs some text.");
    }
    if (body.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(body)) {
      throw new NoticeRefused("body.not-text", "The notice holds a character that is not text.");
    }
    int characters = body.codePointCount(0, body.length());
    if (characters > MAX_CHARACTERS) {
      throw new NoticeRefused(
          "body.too-long",
          "A notice has at most " + MAX_CHARACTERS + " characters, this one has " + characters);
    }
    return new Notice(Uuid7.at(now), body, now);
  }
}
