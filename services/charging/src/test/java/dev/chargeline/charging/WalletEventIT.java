package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.application.BalanceBook;
import dev.chargeline.charging.domain.Charge;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class WalletEventIT extends ApiTest {

  @Autowired private BalanceBook book;

  @Test
  void theEventsTellTheWholeStoryOfTheWallet() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    topUp(account, "30.00");
    line(account, main(plan("10.00", 3072), JANUARY));
    itIs(FEBRUARY);
    renew();
    assertThat(wallet(account)).isEqualByComparingTo("6.00");
    assertThat(told()).isEqualByComparingTo("6.00");

    JsonNode charge = sent("charge.recorded").getLast();
    reverse(account, charge);

    assertThat(wallet(account)).isEqualByComparingTo("18.00");
    assertThat(told()).isEqualByComparingTo("18.00");
    changeByHand(account, "-3.50");
    assertThat(wallet(account)).isEqualByComparingTo("14.50");
    assertThat(told()).isEqualByComparingTo("14.50");
    JsonNode back = sent("charge.reversed").getFirst();
    assertThat(back.get("reverses").asString()).isEqualTo(charge.get("chargeId").asString());
    assertThat(back.get("eventEnd").asString()).isEqualTo(charge.get("eventEnd").asString());
    assertThat(new BigDecimal(back.get("net").asString())).isEqualByComparingTo("-10.00");
    assertThat(new BigDecimal(back.get("tax").asString())).isEqualByComparingTo("-2.00");
    everythingAddsUp();
  }

  @Test
  void aChargeIsReversedOnceAndOnlyForItsOwnAccount() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    UUID other = account("PREPAID");
    topUp(account, "12.00");
    line(account, main(plan("10.00", 3072), JANUARY));
    JsonNode charge = sent("charge.recorded").getFirst();

    reverse(other, charge);
    reverse(account, charge);
    reverse(account, charge);

    assertThat(wallet(account)).isEqualByComparingTo("12.00");
    assertThat(wallet(other)).isEqualByComparingTo("0");
    assertThat(sent("charge.reversed")).hasSize(1);
    everythingAddsUp();
  }

  private void changeByHand(UUID account, String amount) {
    UUID bucket =
        owner()
            .queryForObject(
                "select id from bucket where account_id = ? and kind = 'WALLET'",
                UUID.class,
                account);
    Answer asked =
        post(
            person("nadia.agent", "agent"),
            API + "/accounts/" + account + "/balance-changes",
            Map.of(
                "bucketId", bucket, "amount", amount, "reasonCode", "GOODWILL", "note", "A test"));
    assertThat(
            post(
                    person("otto.supervisor", "agent-supervisor"),
                    API + "/balance-changes/" + asked.text("id") + "/approve",
                    null)
                .status())
        .isEqualTo(200);
  }

  private void reverse(UUID account, JsonNode charge) {
    doInside(
        () ->
            book.reverse(
                book.lock(account).orElseThrow(),
                Charge.Source.valueOf(charge.get("source").asString()),
                List.of(charge.get("sourceRef").asString())));
  }

  private BigDecimal told() {
    BigDecimal paidIn =
        sent("wallet.changed").stream()
            .map(event -> new BigDecimal(event.get("amount").asString()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return Stream.of("charge.recorded", "charge.reversed")
        .flatMap(type -> sent(type).stream())
        .map(event -> new BigDecimal(event.get("gross").asString()))
        .reduce(paidIn, BigDecimal::subtract);
  }
}
