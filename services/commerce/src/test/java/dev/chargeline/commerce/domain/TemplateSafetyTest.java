package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.commerce.domain.TemplateRefused.Reason;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TemplateSafetyTest {

  private static final Set<String> KNOWN = Set.of("customer", "used");

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{{7*7}}",
        "<script>alert(1)</script>",
        "${7*7} #{7*7} %s \\1 $1",
        "{{ }} {{}} {used} {{used}",
        "{{used.class}}"
      })
  void nothingInATemplateIsCarriedOut(String text) {
    assertThat(MessageText.rendered(text, Map.of("used", "40.00 EUR"))).isEqualTo(text);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{{7*7}}", "{{used}}", "<script>alert(1)</script>", "$1 \\ ${used}"})
  void aValueIsNeverReadAsATemplate(String name) {
    assertThat(
            MessageText.rendered(
                "Hello {{customer}}, {{ used }}.", Map.of("customer", name, "used", "1 GB")))
        .isEqualTo("Hello " + name + ", 1 GB.");
  }

  @Test
  void aValueStaysOnItsLine() {
    assertThat(
            MessageText.rendered(
                "Hello {{customer}}!",
                Map.of("customer", "Mira\r\nBcc: all@example.com\u2028\u0000\u202Ex")))
        .isEqualTo("Hello Mira Bcc: all@example.com x!");
  }

  @Test
  void aMissingValueLeavesNoGap() {
    assertThatThrownBy(() -> MessageText.rendered("Until {{until}}", Map.of("used", "1")))
        .isInstanceOf(ValueMissing.class)
        .hasMessageContaining("until");
  }

  @Test
  void anUnknownPlaceholderIsRefusedWithItsName() {
    assertThat(faults(MessageChannel.EMAIL, "About {{nmae}}", "Used {{used}}, {{iban}}"))
        .containsExactly(
            "placeholder.unknown /subject There is no value {{nmae}} for this message.",
            "placeholder.unknown /body There is no value {{iban}} for this message.");
  }

  @Test
  void aTextFitsItsChannel() {
    assertThat(faults(MessageChannel.SMS, "Subject", "x".repeat(481)))
        .containsExactly(
            "subject.not-possible /subject An SMS has no subject.",
            "body.too-long /body An SMS text has up to 480 characters.");
    assertThat(faults(MessageChannel.EMAIL, null, " "))
        .containsExactly(
            "subject.missing /subject Give the email a subject.",
            "body.missing /body Write the text of the message.");
    assertThat(faults(MessageChannel.EMAIL, "One\nBcc: two", "x".repeat(10_001)))
        .containsExactly(
            "subject.invalid /subject The subject is one line that can be seen.",
            "body.too-long /body An email text has up to 10000 characters.");
    assertThat(faults(MessageChannel.EMAIL, "s".repeat(151), "bell\u0007"))
        .containsExactly(
            "subject.too-long /subject A subject has up to 150 characters.",
            "body.invalid /body The text has a character that cannot be seen.");
    MessageText.check(MessageChannel.EMAIL, "Hello {{customer}}", "One\n\n{{used}}", KNOWN);
    MessageText.check(MessageChannel.SMS, null, "One {{used}}", KNOWN);
  }

  private static List<String> faults(MessageChannel channel, String subject, String body) {
    try {
      MessageText.check(channel, subject, body, KNOWN);
      return List.of();
    } catch (TemplateRefused refused) {
      assertThat(refused.reason()).isEqualTo(Reason.INVALID);
      return refused.faults().stream()
          .map(fault -> fault.code() + " " + fault.pointer() + " " + fault.detail())
          .toList();
    }
  }
}
