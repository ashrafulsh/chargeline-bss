package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PrepaidRenewalIT extends ChargingTest {

  @Test
  void aRenewalWaitsForTheTopUp() {
    itIs("2026-12-20T09:00:00Z");
    UUID account = account("PREPAID");
    topUp(account, "5.00");
    itIs(JANUARY);
    UUID line = line(account, main(plan("10.00", 3072), JANUARY));

    assertThat(allowances(account)).isEmpty();
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    JsonNode failed = sent("period.renewal-failed").getFirst();
    assertThat(failed.get("price").asString()).isEqualTo("12.00");
    assertThat(failed.get("available").asString()).isEqualTo("5.000000");

    topUp(account, "10.00");

    assertThat(wallet(account)).isEqualByComparingTo("3.00");
    assertThat(allowances(account)).containsExactly("3072 MiB " + JANUARY + " " + FEBRUARY);
    JsonNode charge = sent("charge.recorded").getFirst();
    assertThat(charge.get("subscriptionId").asString()).isEqualTo(line.toString());
    assertThat(charge.get("source").asString()).isEqualTo("RENEWAL");
    assertThat(charge.get("net").asString()).isEqualTo("10.00");
    assertThat(charge.get("tax").asString()).isEqualTo("2.00");
    assertThat(charge.get("gross").asString()).isEqualTo("12.00");
    assertThat(sent("period.renewal-failed")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void aRenewalOnTheTenthDayCostsAndGivesTheRestOfThePeriod() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    line(account, main(plan("10.00", 3072), JANUARY));
    itIs("2027-01-10T09:00:00Z");

    topUp(account, "10.00");

    assertThat(wallet(account)).isEqualByComparingTo("1.48");
    assertThat(allowances(account)).containsExactly("2181 MiB 2027-01-10T09:00:00Z " + FEBRUARY);
  }

  @Test
  void thePeriodIsPaidAtItsStartAndNotADayAhead() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    topUp(account, "30.00");
    line(account, main(plan("10.00", 3072), JANUARY));
    itIs("2027-01-31T10:00:00Z");
    renew();
    assertThat(wallet(account)).isEqualByComparingTo("18.00");

    itIs(FEBRUARY);
    renew();
    renew();

    assertThat(wallet(account)).isEqualByComparingTo("6.00");
    assertThat(allowances(account)).hasSize(2);
    itIs("2027-02-28T23:00:00Z");
    renew();
    renew();
    assertThat(wallet(account)).isEqualByComparingTo("6.00");
    assertThat(sent("period.renewal-failed")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void aPlanChangeThatIsToldAfterTheRenewalGivesTheOldPriceBack() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    topUp(account, "40.00");
    Item before = main(plan("10.00", 3072), JANUARY);
    UUID line = line(account, before);
    itIs(FEBRUARY);
    renew();
    assertThat(wallet(account)).isEqualByComparingTo("16.00");
    itIs("2027-01-31T23:05:00Z");
    Item after = main(plan("20.00", 5120), FEBRUARY);

    lineIs(account, line, "ACTIVE", before.until(FEBRUARY), after);
    lineIs(account, line, "ACTIVE", before.until(FEBRUARY), after);

    assertThat(wallet(account)).isEqualByComparingTo("4.00");
    assertThat(sent("charge.reversed")).hasSize(1);
    assertThat(allowances(account))
        .containsExactlyInAnyOrder(
            "3072 MiB " + JANUARY + " " + FEBRUARY,
            "3072 MiB " + FEBRUARY + " " + FEBRUARY,
            "5120 MiB " + FEBRUARY + " 2027-02-28T23:00:00Z");
    everythingAddsUp();
  }

  @Test
  void anEndThatIsAnnouncedIsNotPaidFor() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    topUp(account, "30.00");
    Item only = main(plan("10.00", 3072), JANUARY);
    UUID line = line(account, only);
    hears(
        "charging-accounts",
        event(
            "subscription.changed",
            account,
            lineFacts(account, line, "PENDING_TERMINATE", only).put("terminateAt", FEBRUARY)));

    itIs(FEBRUARY);
    renew();
    assertThat(wallet(account)).isEqualByComparingTo("18.00");

    itIs("2027-02-01T09:00:00Z");
    lineIs(account, line, "TERMINATED", only.until(FEBRUARY));
    assertThat(wallet(account)).isEqualByComparingTo("18.00");
    assertThat(allowances(account)).hasSize(1);
  }

  @Test
  void onlyMoneyThatArrivesTriesAnUnpaidRenewalAgain() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    topUp(account, "5.00");
    line(account, main(plan("10.00", 3072), JANUARY));
    itIs("2027-01-20T09:00:00Z");

    hears("charging-accounts", event("account.changed", account, accountFacts(account, "PREPAID")));
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    assertThat(allowances(account)).isEmpty();

    topUp(account, "1.00");
    assertThat(wallet(account)).isEqualByComparingTo("1.36");
    assertThat(allowances(account)).hasSize(1);
  }

  @Test
  void thePlansOfAllLinesComeBeforeAnyExtra() {
    itIs(JANUARY);
    UUID account = account("PREPAID");
    UUID offer = plan("10.00", 3072);
    Item first = main(offer, JANUARY);
    Item extra = addOn(offer, JANUARY, null);
    Item second = main(offer, JANUARY);
    lineIs(
        account, new UUID(1, UUID.randomUUID().getLeastSignificantBits()), "ACTIVE", first, extra);
    lineIs(account, new UUID(-1, UUID.randomUUID().getLeastSignificantBits()), "ACTIVE", second);

    topUp(account, "24.00");

    assertThat(
            owner()
                .queryForList(
                    "select item_ref from allowance_period where tenant_id = ? and state = 'OPEN'",
                    UUID.class,
                    operator))
        .containsExactlyInAnyOrder(first.id(), second.id());
    assertThat(wallet(account)).isEqualByComparingTo("0");
  }
}
