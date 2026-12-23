package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class NoticeTest {

  private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");
  private static final String OUTSIDE_THE_BASIC_PLANE = "\uD83D\uDCE1";

  @Test
  void rejectsBodyOver280() {
    assertRefused("x".repeat(281), "body.too-long");
    assertRefused(OUTSIDE_THE_BASIC_PLANE.repeat(281), "body.too-long");
  }

  @Test
  void accepts280CharactersHoweverManyBytesTheyTake() {
    assertThat(Notice.write("x".repeat(280), NOW).body()).hasSize(280);
    assertThat(Notice.write(OUTSIDE_THE_BASIC_PLANE.repeat(280), NOW).body()).hasSize(560);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " ", "\t\r\n"})
  void rejectsEmptyBody(String body) {
    assertRefused(body, "body.empty");
  }

  @ParameterizedTest
  @ValueSource(strings = {"a\u0000b", "half a character \uD83D"})
  void rejectsWhatCannotBeStoredAsText(String body) {
    assertRefused(body, "body.not-text");
  }

  @Test
  void keepsTheTextAndTheMomentAsGiven() {
    Notice notice = Notice.write(" <b>Planned work</b> ", NOW);

    assertThat(notice.body()).isEqualTo(" <b>Planned work</b> ");
    assertThat(notice.createdAt()).isEqualTo(NOW);
    assertThat(notice.id().getMostSignificantBits() >>> 16).isEqualTo(NOW.toEpochMilli());
  }

  private static void assertRefused(String body, String code) {
    assertThatExceptionOfType(NoticeRefused.class)
        .isThrownBy(() -> Notice.write(body, NOW))
        .satisfies(refused -> assertThat(refused.code()).isEqualTo(code));
  }
}
