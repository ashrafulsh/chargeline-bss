package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReverseTwiceIT extends CorrectionScenes {

  @Test
  void theSecondReversalIsRefused() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    used(line, "1", 10, 10 * STEP, 0);
    UUID charge = chargeOf(line, 0);

    Answer first = reversed(charge);
    Answer second = reversed(charge);

    assertThat(first.status()).isEqualTo(201);
    assertThat(first.text("reverses")).isEqualTo(charge.toString());
    assertThat(first.text("net")).isEqualTo("-0.010000");
    assertThat(first.body().at("/explanation/reason").asString()).isEqualTo("Charged wrong");
    assertThat(second.status()).isEqualTo(409);
    assertThat(second.problem()).isEqualTo("charge.reversed");
    assertThat(story(line))
        .containsExactly("RECORD v1 1024000 0.010000", "REVERSAL v1 -1024000 -0.010000");
    assertThat(sent("charge.reversed")).hasSize(1);
    assertThat(sent("charge.reversed").getFirst().get("periodStart").asString())
        .isEqualTo("2027-01-01");
    everythingAddsUp();
  }

  @Test
  void manyPeopleAtOnceReverseOnce() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    used(line, "1", 10, 10 * STEP, 0);
    UUID charge = chargeOf(line, 0);

    var answers =
        atTheSameTime(
            Stream.<Callable<Answer>>generate(() -> () -> reversed(charge)).limit(8).toList());

    assertThat(answers).filteredOn(answer -> answer.status() == 201).hasSize(1);
    assertThat(answers).allMatch(answer -> answer.status() < 500 || answer.status() == 503);
    assertThat(money(line)).isEqualTo("0.000000");
    assertThat(charges(line)).isEqualTo(2);
    everythingAddsUp();
  }

  @Test
  void aReversalAndAMonthlyFeeAreNotReversed() {
    UUID line = lineOf("PREPAID", "10.00", 0, false, "20.00");
    used(line, "1", 10, STEP, 0);
    UUID back = UUID.fromString(reversed(chargeOf(line, 0)).text("id"));
    UUID fee =
        owner()
            .queryForObject(
                "select id from charge where subscription_id = ? and source = 'RENEWAL'",
                UUID.class,
                line);

    assertThat(reversed(back).problem()).isEqualTo("charge.not-usage");
    assertThat(reversed(fee).problem()).isEqualTo("charge.not-usage");
    assertThat(reversed(UUID.randomUUID()).status()).isEqualTo(404);
  }

  @ParameterizedTest
  @ValueSource(strings = {"agent", "agent-supervisor", "finance-controller", "customer", "auditor"})
  void onlyABillingOperatorReverses(String role) {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    used(line, "1", 10, STEP, 0);

    Answer answer =
        post(
            person("somebody", role),
            API + "/charges/" + chargeOf(line, 0) + "/reverse",
            Map.of("reason", "Mine"));

    assertThat(answer.status()).isEqualTo(403);
    assertThat(money(line)).isEqualTo("0.001000");
  }

  @Test
  void aReversalNeedsAReason() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    used(line, "1", 10, STEP, 0);

    Answer answer =
        post(tomas, API + "/charges/" + chargeOf(line, 0) + "/reverse", Map.of("reason", "   "));

    assertThat(answer.status()).isBetween(400, 422);
    assertThat(money(line)).isEqualTo("0.001000");
  }
}
