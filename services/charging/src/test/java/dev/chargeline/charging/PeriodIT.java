package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class PeriodIT extends ChargingTest {

  @Test
  void aNewLineGetsItsPartOfThePeriodAndTheNextOneADayAhead() {
    itIs(SIXTEENTH);
    UUID account = account("POSTPAID");
    line(account, main(plan("20.00", 5120), SIXTEENTH));

    assertThat(allowances(account)).containsExactly("2643 MiB 2027-01-16T09:00:00Z " + FEBRUARY);

    itIs("2027-01-30T22:59:00Z");
    renew();
    assertThat(allowances(account)).hasSize(1);

    itIs("2027-01-30T23:00:00Z");
    renew();
    renew();
    assertThat(allowances(account))
        .containsExactly(
            "2643 MiB 2027-01-16T09:00:00Z " + FEBRUARY,
            "5120 MiB " + FEBRUARY + " 2027-02-28T23:00:00Z");
    assertThat(sent("period.renewed"))
        .extracting(event -> event.get("periodStart").asString())
        .containsExactly("2027-01-01", "2027-02-01");
    assertThat(sent("charge.recorded")).isEmpty();
    everythingAddsUp();
  }

  @Test
  void twoJobsAndACallAtOnceMakeOnePeriod() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    line(account, main(plan("20.00", 5120), JANUARY));
    itIs("2027-01-31T10:00:00Z");

    atTheSameTime(
        IntStream.range(0, 9)
            .mapToObj(
                number ->
                    (java.util.concurrent.Callable<Void>)
                        () -> {
                          if (number % 3 == 0) {
                            doInside(() -> periods.arrange(account));
                          } else {
                            renew();
                          }
                          return null;
                        })
            .toList());

    assertThat(allowances(account)).hasSize(2);
    assertThat(sent("period.renewed")).hasSize(2);
    everythingAddsUp();
  }

  @Test
  void aPlanChangeNowEndsTheOldAllowanceAndGivesAPartOfTheNew() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    Item before = main(plan("20.00", 5120), JANUARY);
    UUID line = line(account, before);
    itIs(SIXTEENTH);

    lineIs(account, line, "ACTIVE", before.until(SIXTEENTH), main(plan("35.00", 40960), SIXTEENTH));

    assertThat(allowances(account))
        .containsExactly(
            "5120 MiB " + JANUARY + " 2027-01-16T09:00:00Z",
            "21141 MiB 2027-01-16T09:00:00Z " + FEBRUARY);
    everythingAddsUp();
  }

  @Test
  void aLineThatEndsTakesTheNextPeriodBack() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    Item only = main(plan("20.00", 5120), JANUARY);
    UUID line = line(account, only);
    itIs("2027-01-31T10:00:00Z");
    renew();

    lineIs(account, line, "TERMINATED", only.until("2027-01-31T10:00:00Z"));

    assertThat(allowances(account))
        .containsExactly(
            "5120 MiB " + JANUARY + " 2027-01-31T10:00:00Z",
            "5120 MiB " + FEBRUARY + " " + FEBRUARY);
    itIs("2027-02-28T10:00:00Z");
    renew();
    assertThat(allowances(account)).hasSize(2);
  }

  @Test
  void anOlderEventChangesNothing() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    ObjectNode old = accountFacts(account, "POSTPAID").put("creditLimit", "50");
    ObjectNode newer = accountFacts(account, "POSTPAID").put("creditLimit", "300");
    line(account, main(plan("20.00", 5120), JANUARY));

    hears("charging-accounts", event("account.changed", account, newer));
    hears("charging-accounts", event("account.changed", account, old));

    assertThat(credit(account)).isEqualTo("300.000000 0.000000");
    everythingAddsUp();
  }

  @Test
  void aCreditLimitMayFallBelowWhatIsUsed() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    line(account, main(plan("20.00", 5120), JANUARY));
    owner().update("update bucket set used = 60 where account_id = ? and kind = 'CREDIT'", account);

    hears(
        "charging-accounts",
        event(
            "account.changed",
            account,
            accountFacts(account, "POSTPAID").put("creditLimit", "50")));

    assertThat(credit(account)).isEqualTo("50.000000 60.000000");
  }

  @Test
  void anotherCycleDayTwiceOnTheLastDayLeavesOnePeriod() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    line(account, main(plan("20.00", 5120), JANUARY));
    itIs("2027-01-31T10:00:00Z");
    renew();

    for (int day : List.of(20, 15)) {
      hears(
          "charging-accounts",
          event(
              "account.changed",
              account,
              accountFacts(account, "POSTPAID")
                  .put("nextCycleDay", day)
                  .put("nextCycleFrom", "2027-02-01")));
    }

    assertThat(allowances(account))
        .containsExactly(
            "5120 MiB " + JANUARY + " " + FEBRUARY,
            "5120 MiB " + FEBRUARY + " 2027-02-14T23:00:00Z");
    itIs("2027-02-05T10:00:00Z");
    hears(
        "charging-accounts",
        event(
            "account.changed",
            account,
            accountFacts(account, "POSTPAID").put("cycleDay", 15).put("cycleFrom", "2027-02-01")));
    assertThat(allowances(account)).hasSize(2);
    itIs("2027-02-14T10:00:00Z");
    renew();
    assertThat(allowances(account)).hasSize(3).last().asString().contains("2027-03-14T23:00:00Z");
  }

  @Test
  void anUnknownOfferStopsTheLineUntilItIsKnown() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    UUID line = UUID.randomUUID();
    UUID offer = UUID.randomUUID();
    ObjectNode facts = lineFacts(account, line, "ACTIVE", main(offer, JANUARY));

    assertThatThrownBy(
            () -> hears("charging-accounts", event("subscription.activated", account, facts)))
        .hasMessageContaining(offer.toString());
    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from charged_subscription where id = ?", Long.class, line))
        .isZero();

    hears(
        "charging-offers",
        event(
            "offering.published",
            offer,
            offerFacts(offer, "RECURRING", "20.00", 5120, "CYCLE", false)));
    hears("charging-accounts", event("subscription.activated", account, facts));
    assertThat(allowances(account)).hasSize(1);
  }

  @Test
  void aSharedAllowanceIsThereForEveryLine() {
    itIs(JANUARY);
    UUID account = account("POSTPAID");
    line(account, main(plan("35.00", 40960, true), JANUARY));

    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from bucket where account_id = ? and kind = 'ALLOWANCE'"
                        + " and subscription_id is null",
                    Long.class,
                    account))
        .isEqualTo(1);
  }

  @Test
  void fiftyLinesCostAsManyTripsAsOne() {
    itIs(JANUARY);
    UUID plan = plan("20.00", 5120);
    UUID one = account("POSTPAID");
    line(one, main(plan, JANUARY));
    UUID many = account("POSTPAID");
    hears(
        "charging-accounts",
        IntStream.range(0, 50)
            .mapToObj(
                number ->
                    event(
                        "subscription.activated",
                        many,
                        lineFacts(many, UUID.randomUUID(), "ACTIVE", main(plan, JANUARY))))
            .toArray(dev.chargeline.platform.messaging.Envelope[]::new));
    itIs("2027-01-31T10:00:00Z");

    int forOne = trips.during(() -> doInside(() -> periods.arrange(one)));
    int forFifty = trips.during(() -> doInside(() -> periods.arrange(many)));

    assertThat(allowances(many)).hasSize(100);
    assertThat(forFifty).isEqualTo(forOne).isLessThanOrEqualTo(20);
  }

  @Test
  void anItemThatEndedBeforeItWasHeardOfStillHasItsPeriod() {
    UUID before = plan("20.00", 5120);
    UUID after = plan("35.00", 40960);
    itIs(SIXTEENTH);
    UUID account = account("POSTPAID");

    line(account, main(before, JANUARY).until(SIXTEENTH), main(after, SIXTEENTH));

    assertThat(allowances(account))
        .containsExactly(
            "5120 MiB " + JANUARY + " 2027-01-16T09:00:00Z",
            "21141 MiB 2027-01-16T09:00:00Z " + FEBRUARY);
  }

  private static String credit(UUID account) {
    return owner()
        .queryForObject(
            "select granted || ' ' || used from bucket where account_id = ? and kind = 'CREDIT'",
            String.class,
            account);
  }
}
