package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.node.ObjectNode;

@ActiveProfiles("demo")
class DemoBalancesIT extends ChargingTest {

  @BeforeEach
  void larkfield() {
    owner()
        .update(
            "insert into tenant (id, slug, name, currency, zone, number_prefix)"
                + " values (?, 'larkfield', 'Larkfield Mobile', 'EUR', 'Europe/Berlin', 'LK')"
                + " on conflict do nothing",
            operator);
    operator = owner().queryForObject("select id from tenant where slug = 'larkfield'", UUID.class);
  }

  @Test
  void tobiasHasFiveEurosAndALittleData() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    ObjectNode facts =
        lineFacts(account, UUID.randomUUID(), "ACTIVE", main(plan("10.00", 3072), JANUARY));
    facts.put("msisdn", "+9995550101");
    hears("charging-accounts", event("subscription.changed", account, facts));

    await()
        .atMost(PATIENCE)
        .untilAsserted(() -> assertThat(wallet(account)).isEqualByComparingTo("5.00"));

    assertThat(
            owner()
                .queryForObject(
                    "select granted - used - reserved from bucket"
                        + " where account_id = ? and unit = 'BYTE'",
                    BigDecimal.class,
                    account))
        .isEqualByComparingTo(BigDecimal.valueOf(25 * MIB));
    BigDecimal cameIn =
        sent("wallet.changed").stream()
            .map(event -> new BigDecimal(event.get("amount").asString()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal charged =
        sent("charge.recorded").stream()
            .map(event -> new BigDecimal(event.get("gross").asString()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(cameIn.subtract(charged)).isEqualByComparingTo("5.00");
    everythingAddsUp();
  }
}
