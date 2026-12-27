package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.Arrangement.Changes;
import dev.chargeline.charging.domain.Arrangement.KnownPeriod;
import dev.chargeline.charging.domain.Arrangement.NewEnd;
import dev.chargeline.charging.domain.Arrangement.Opening;
import dev.chargeline.charging.domain.Arrangement.PeriodKey;
import dev.chargeline.charging.domain.Arrangement.Scene;
import dev.chargeline.charging.domain.Arrangement.State;
import dev.chargeline.charging.domain.Bucket.Kind;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Line.Role;
import dev.chargeline.charging.domain.Plan.Allowance;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.Plan.Validity;
import dev.chargeline.platform.core.CycleDay;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ArrangementTest {

  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  private static final UUID ACCOUNT = new UUID(1, 1);
  private static final UUID LINE = new UUID(2, 1);
  private static final UUID MAIN = new UUID(3, 1);
  private static final UUID OTHER = new UUID(3, 2);
  private static final long MIB = 1L << 20;
  private static final Instant JANUARY = Instant.parse("2026-12-31T23:00:00Z");
  private static final Instant FEBRUARY = Instant.parse("2027-01-31T23:00:00Z");
  private static final Instant MARCH = Instant.parse("2027-02-28T23:00:00Z");
  private static final Instant SIXTEENTH = Instant.parse("2027-01-16T09:00:00Z");
  private static final LocalDate FIRST_OF_JANUARY = LocalDate.of(2027, 1, 1);
  private static final LocalDate FIRST_OF_FEBRUARY = LocalDate.of(2027, 2, 1);

  private static final Plan FIELD_20 =
      plan("20.00", allowance(10, AllowanceUnit.BYTE, 5120 * MIB, false));
  private static final Plan FIELD_35 =
      plan(
          "35.00",
          allowance(10, AllowanceUnit.BYTE, 40960 * MIB, true),
          allowance(30, AllowanceUnit.SECOND, 60000, true),
          allowance(40, AllowanceUnit.MESSAGE, 500, true));
  private static final Plan POCKET_10 =
      plan("10.00", allowance(10, AllowanceUnit.BYTE, 3072 * MIB, false));
  private static final Plan EXTRA =
      new Plan(
          UUID.randomUUID(),
          "EXTRA",
          "Extra",
          List.of(price(PriceKind.ONE_TIME, "4.99", "5.99")),
          List.of(
              new Allowance(
                  List.of(10),
                  AllowanceUnit.BYTE,
                  5120 * MIB,
                  Validity.ADDON_CYCLE,
                  10,
                  false,
                  true)));

  private Account account = postpaid("200");
  private final List<Item> items = new ArrayList<>();
  private final List<KnownPeriod> periods = new ArrayList<>();
  private final List<Bucket> buckets = new ArrayList<>();
  private long ids = 1;

  private static Plan plan(String monthly, Allowance... allowances) {
    BigDecimal net = new BigDecimal(monthly);
    return new Plan(
        UUID.randomUUID(),
        "PLAN",
        "Plan",
        List.of(
            price(PriceKind.USAGE, "0.001", "0.0012"),
            price(
                PriceKind.RECURRING, monthly, net.multiply(new BigDecimal("1.2")).toPlainString())),
        List.of(allowances));
  }

  private static Price price(PriceKind kind, String net, String gross) {
    return new Price(
        kind,
        null,
        null,
        new BigDecimal(net),
        new BigDecimal(gross),
        null,
        null,
        "DEMO-STD",
        new BigDecimal("0.20"));
  }

  private static Allowance allowance(int group, AllowanceUnit unit, long amount, boolean shared) {
    return new Allowance(List.of(group), unit, amount, Validity.CYCLE, 20, shared, false);
  }

  private static Account postpaid(String limit) {
    return account(Account.Kind.POSTPAID, new BigDecimal(limit), CycleDay.of(1), null);
  }

  private static Account prepaid() {
    return account(Account.Kind.PREPAID, null, CycleDay.of(1), null);
  }

  private static Account account(
      Account.Kind kind, BigDecimal limit, CycleDay day, LocalDate from) {
    return new Account(
        ACCOUNT, new UUID(9, 9), kind, "EUR", new Cycle(day, from, BERLIN), limit, 7, null, 1);
  }

  private void runs(UUID item, Plan plan, Instant from, Instant to) {
    runs(item, Role.MAIN, plan, from, to);
  }

  private void runs(UUID item, Role role, Plan plan, Instant from, Instant to) {
    items.removeIf(old -> old.itemId().equals(item));
    items.add(new Item(item, role, plan.versionId(), from, to));
  }

  private Changes at(Instant now) {
    return at(now, false);
  }

  private Changes at(Instant now, boolean moneyCame) {
    Changes changes =
        Arrangement.of(
            new Scene(
                account,
                List.of(new Line(LINE, List.copyOf(items))),
                id ->
                    Stream.of(FIELD_20, FIELD_35, POCKET_10, EXTRA)
                        .filter(plan -> plan.versionId().equals(id))
                        .findFirst()
                        .orElseThrow(),
                List.copyOf(periods),
                List.copyOf(buckets),
                List.of(),
                moneyCame),
            now,
            () -> new UUID(4, ids++));
    for (Opening opening : changes.openings()) {
      periods.removeIf(old -> old.key().equals(opening.period().key()));
      periods.add(opening.period());
      if (opening.payment() != null && opening.period().state() == State.OPEN) {
        addToTheWallet(opening.payment().gross().negate());
      }
    }
    buckets.addAll(changes.made());
    return changes;
  }

  private void addToTheWallet(BigDecimal amount) {
    buckets.replaceAll(
        bucket ->
            bucket.kind() == Kind.WALLET
                ? copy(bucket, bucket.granted().add(amount), bucket.validTo())
                : bucket);
  }

  private static Bucket copy(Bucket bucket, BigDecimal granted, Instant to) {
    return new Bucket(
        bucket.id(),
        bucket.accountId(),
        bucket.subscriptionId(),
        bucket.kind(),
        bucket.unit(),
        bucket.liftedAt(),
        bucket.ratingGroups(),
        granted,
        bucket.used(),
        bucket.reserved(),
        bucket.priority(),
        bucket.validFrom(),
        to,
        bucket.source(),
        bucket.sourceRef());
  }

  private static List<Bucket> allowances(Changes changes) {
    return changes.made().stream().filter(bucket -> bucket.kind() == Kind.ALLOWANCE).toList();
  }

  private BigDecimal wallet() {
    return buckets.stream()
        .filter(bucket -> bucket.kind() == Kind.WALLET)
        .findFirst()
        .orElseThrow()
        .free();
  }

  @Test
  void aLineThatStartsInsideAPeriodGetsItsPart() {
    runs(MAIN, FIELD_20, SIXTEENTH, null);

    Changes changes = at(SIXTEENTH);

    assertThat(allowances(changes))
        .singleElement()
        .satisfies(
            bucket -> {
              assertThat(bucket.granted()).isEqualByComparingTo(BigDecimal.valueOf(2643 * MIB));
              assertThat(bucket.validFrom()).isEqualTo(SIXTEENTH);
              assertThat(bucket.validTo()).isEqualTo(FEBRUARY);
              assertThat(bucket.subscriptionId()).isEqualTo(LINE);
              assertThat(bucket.priority()).isEqualTo(20);
              assertThat(bucket.ratingGroups()).containsExactly(10);
              assertThat(bucket.unit()).isEqualTo(Bucket.Unit.BYTE);
              assertThat(bucket.sourceRef()).isEqualTo(MAIN + ":2027-01-01:0");
            });
    assertThat(changes.openings())
        .extracting(Opening::period)
        .containsExactly(
            new KnownPeriod(
                new PeriodKey(LINE, MAIN, FIRST_OF_JANUARY), FIRST_OF_FEBRUARY, State.OPEN));
    assertThat(changes.openings().getFirst().payment()).isNull();
    assertThat(changes.renewAt()).isEqualTo(Instant.parse("2027-01-30T23:00:00Z"));
  }

  @Test
  void thePostpaidAccountHasOneCreditForEachPeriod() {
    runs(MAIN, FIELD_20, SIXTEENTH, null);

    Bucket credit = at(SIXTEENTH).made().getFirst();

    assertThat(credit.kind()).isEqualTo(Kind.CREDIT);
    assertThat(credit.kind().role()).isEqualTo(Bucket.Role.LIMIT);
    assertThat(credit.granted()).isEqualByComparingTo("200");
    assertThat(credit.subscriptionId()).isNull();
    assertThat(credit.ratingGroups()).containsExactly(10, 20, 30, 40, 50);
    assertThat(credit.validFrom()).isEqualTo(JANUARY);
    assertThat(credit.validTo()).isEqualTo(FEBRUARY);
    assertThat(credit.sourceRef()).isEqualTo(ACCOUNT + ":2027-01-01");
    assertThat(at(SIXTEENTH).made()).isEmpty();
  }

  @Test
  void whatIsShareableBelongsToNoLine() {
    runs(MAIN, FIELD_35, SIXTEENTH, null);

    assertThat(allowances(at(SIXTEENTH)))
        .allSatisfy(bucket -> assertThat(bucket.subscriptionId()).isNull())
        .extracting(bucket -> bucket.granted().longValueExact())
        .containsExactly(21141 * MIB, 517 * 60L, 259L);
  }

  @Test
  void theNextPeriodIsMadeADayAheadAndOnlyOnce() {
    runs(MAIN, FIELD_20, SIXTEENTH, null);
    at(SIXTEENTH);

    assertThat(at(Instant.parse("2027-01-30T22:59:59Z")).made()).isEmpty();
    Changes next = at(Instant.parse("2027-01-30T23:00:00Z"));

    assertThat(allowances(next))
        .singleElement()
        .satisfies(
            bucket -> {
              assertThat(bucket.granted()).isEqualByComparingTo(BigDecimal.valueOf(5120 * MIB));
              assertThat(bucket.validFrom()).isEqualTo(FEBRUARY);
              assertThat(bucket.validTo()).isEqualTo(MARCH);
            });
    assertThat(next.made()).hasSize(2);
    assertThat(next.renewAt()).isEqualTo(Instant.parse("2027-02-27T23:00:00Z"));
    Changes again = at(Instant.parse("2027-01-31T10:00:00Z"));
    assertThat(again.made()).isEmpty();
    assertThat(again.openings()).isEmpty();
    assertThat(again.ends()).isEmpty();
    assertThat(again.moved()).isEmpty();
  }

  @Test
  void aPlanChangeEndsTheOldAllowanceAtThatInstant() {
    runs(MAIN, FIELD_20, JANUARY, null);
    UUID old = allowances(at(JANUARY)).getFirst().id();
    runs(MAIN, FIELD_20, JANUARY, SIXTEENTH);
    runs(OTHER, FIELD_35, SIXTEENTH, null);

    Changes changes = at(SIXTEENTH);

    assertThat(changes.ends()).containsExactly(new NewEnd(old, SIXTEENTH));
    assertThat(allowances(changes).getFirst().granted())
        .isEqualByComparingTo(BigDecimal.valueOf(21141 * MIB));
  }

  @Test
  void aPlanChangeAtTheCutOffLeavesNothingOfTheOldPlanInTheNewPeriod() {
    runs(MAIN, FIELD_20, JANUARY, null);
    at(JANUARY);
    List<Bucket> ahead = at(Instant.parse("2027-01-31T12:00:00Z")).made();
    runs(MAIN, FIELD_20, JANUARY, FEBRUARY);
    runs(OTHER, FIELD_35, FEBRUARY, null);

    Changes changes = at(FEBRUARY);

    assertThat(changes.ends()).containsExactly(new NewEnd(ahead.getLast().id(), FEBRUARY));
    assertThat(allowances(changes).getFirst().granted())
        .isEqualByComparingTo(BigDecimal.valueOf(40960 * MIB));
    assertThat(allowances(changes)).hasSize(3);
  }

  @Test
  void anItemThatDisappearsTakesItsAllowanceWithIt() {
    runs(MAIN, FIELD_20, JANUARY, null);
    UUID bucket = allowances(at(JANUARY)).getFirst().id();
    items.clear();

    Changes changes = at(SIXTEENTH);

    assertThat(changes.ends()).containsExactly(new NewEnd(bucket, JANUARY));
    assertThat(changes.renewAt()).isNull();
  }

  @Test
  void anotherCreditLimitCountsAtOnceForBothPeriods() {
    runs(MAIN, FIELD_20, JANUARY, null);
    at(Instant.parse("2027-01-31T12:00:00Z"));
    account = postpaid("50");

    List<Movement> limits = at(Instant.parse("2027-01-31T13:00:00Z")).limits();

    assertThat(limits)
        .hasSize(2)
        .allSatisfy(
            movement -> {
              assertThat(movement.granted()).isEqualByComparingTo("-150");
              assertThat(movement.kind()).isEqualTo(Movement.Kind.LIMIT);
              assertThat(movement.refId()).isEqualTo(ACCOUNT + ":7");
            });
  }

  @Test
  void anotherCycleDayMovesTheEndOfWhatWasMadeAhead() {
    runs(MAIN, FIELD_20, JANUARY, null);
    at(JANUARY);
    Instant lastDay = Instant.parse("2027-01-31T12:00:00Z");
    List<Bucket> ahead = at(lastDay).made();
    CycleDay changed = CycleDay.of(1).changedTo(15, LocalDate.of(2027, 1, 31));
    account = account(Account.Kind.POSTPAID, new BigDecimal("200"), changed, null);

    Changes changes = at(lastDay);

    Instant fifteenth = Instant.parse("2027-02-14T23:00:00Z");
    assertThat(changes.ends())
        .containsExactlyInAnyOrder(
            new NewEnd(ahead.getFirst().id(), fifteenth),
            new NewEnd(ahead.getLast().id(), fifteenth));
    assertThat(changes.moved())
        .containsExactly(
            new KnownPeriod(
                new PeriodKey(LINE, MAIN, FIRST_OF_FEBRUARY),
                LocalDate.of(2027, 2, 15),
                State.OPEN));
    assertThat(changes.made()).isEmpty();
  }

  @Test
  void theShortPeriodKeepsItsStartAfterTheNewDayCounts() {
    runs(MAIN, FIELD_20, JANUARY, null);
    at(JANUARY);
    CycleDay changed = CycleDay.of(1).changedTo(15, LocalDate.of(2027, 1, 10));
    account = account(Account.Kind.POSTPAID, new BigDecimal("200"), changed, null);
    assertThat(at(FEBRUARY).made()).hasSize(2);
    account =
        account(
            Account.Kind.POSTPAID,
            new BigDecimal("200"),
            CycleDay.of(15),
            LocalDate.of(2027, 2, 1));

    assertThat(at(Instant.parse("2027-02-05T10:00:00Z")).made()).isEmpty();
  }

  @Test
  void anAddOnIsWholeAndDoesNotComeAgain() {
    runs(MAIN, FIELD_20, JANUARY, null);
    at(JANUARY);
    runs(OTHER, Role.ADDON, EXTRA, SIXTEENTH, null);

    assertThat(allowances(at(SIXTEENTH)))
        .singleElement()
        .satisfies(
            bucket ->
                assertThat(bucket.granted()).isEqualByComparingTo(BigDecimal.valueOf(5120 * MIB)));
    assertThat(allowances(at(FEBRUARY)))
        .singleElement()
        .satisfies(bucket -> assertThat(bucket.sourceRef()).startsWith(MAIN.toString()));
  }

  @Test
  void anEmptyWalletGivesNoAllowanceAndIsSaidOnce() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);

    Changes first = at(JANUARY);

    assertThat(first.made()).extracting(Bucket::kind).containsExactly(Kind.WALLET);
    assertThat(first.openings())
        .singleElement()
        .satisfies(
            opening -> {
              assertThat(opening.period().state()).isEqualTo(State.UNPAID);
              assertThat(opening.payment().gross()).isEqualByComparingTo("12.00");
              assertThat(opening.available()).isEqualByComparingTo("0");
            });
    assertThat(first.renewAt()).isEqualTo(FEBRUARY);
    assertThat(at(JANUARY.plusSeconds(60)).openings()).isEmpty();
    assertThat(at(JANUARY.plusSeconds(60), true).openings()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "2027-01-01T08:00:00Z, 10.00, 12.00, 3072",
    "2027-01-10T08:00:00Z, 7.10, 8.52, 2181",
    "2027-01-31T08:00:00Z, 0.32, 0.38, 100",
  })
  void aLateRenewalPaysAndGetsWhatIsLeftOfThePeriod(
      Instant when, String net, String gross, long mebibytes) {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    at(JANUARY);
    addToTheWallet(new BigDecimal("15"));

    assertThat(at(when).openings()).isEmpty();
    Changes paid = at(when, true);

    Opening opening = paid.openings().getFirst();
    assertThat(opening.period().state()).isEqualTo(State.OPEN);
    assertThat(opening.payment().net()).isEqualByComparingTo(net);
    assertThat(opening.payment().gross()).isEqualByComparingTo(gross);
    assertThat(allowances(paid).getFirst().granted())
        .isEqualByComparingTo(BigDecimal.valueOf(mebibytes * MIB));
    assertThat(allowances(paid).getFirst().validFrom()).isEqualTo(when);
    assertThat(allowances(paid).getFirst().validTo()).isEqualTo(FEBRUARY);
    assertThat(wallet()).isEqualByComparingTo(new BigDecimal("15").subtract(new BigDecimal(gross)));
    assertThat(at(when.plusSeconds(1)).openings()).isEmpty();
  }

  @Test
  void aRenewalThatRunsLateForTheFirstTimeIsWhole() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    at(JANUARY);
    addToTheWallet(new BigDecimal("50"));

    Opening opening = at(FEBRUARY.plusSeconds(200_000)).openings().getFirst();

    assertThat(opening.payment().gross()).isEqualByComparingTo("12.00");
    assertThat(opening.from()).isEqualTo(FEBRUARY);
    assertThat(opening.to()).isEqualTo(MARCH);
  }

  @Test
  void aWalletThatHoldsExactlyThePriceIsEnough() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    at(JANUARY);
    addToTheWallet(new BigDecimal("12.00"));

    at(JANUARY.plusSeconds(60), true);

    assertThat(wallet()).isEqualByComparingTo("0");
  }

  @Test
  void twoLinesArePaidOneAfterTheOther() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    runs(OTHER, POCKET_10, JANUARY.plusSeconds(1), null);
    at(JANUARY.minusSeconds(60));
    addToTheWallet(new BigDecimal("20"));

    assertThat(at(JANUARY.plusSeconds(2)).openings())
        .extracting(opening -> opening.period().key().itemRef() + " " + opening.period().state())
        .containsExactly(MAIN + " OPEN", OTHER + " UNPAID");
    assertThat(wallet()).isEqualByComparingTo("8");
  }

  @Test
  void aPrepaidPlanThatIsOverOrNotYetBegunCostsNothing() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, SIXTEENTH);
    Instant later = SIXTEENTH.plusSeconds(3600);
    runs(OTHER, POCKET_10, later, null);

    Changes changes = at(SIXTEENTH);

    assertThat(changes.openings()).isEmpty();
    assertThat(changes.renewAt()).isEqualTo(later);
  }

  @Test
  void aPrepaidAddOnThatWasPaidWithItsOrderIsOpenedForNothing() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    at(JANUARY);
    runs(OTHER, Role.ADDON, EXTRA, SIXTEENTH, FEBRUARY);

    Changes changes = at(SIXTEENTH);

    assertThat(changes.openings())
        .singleElement()
        .satisfies(opening -> assertThat(opening.payment()).isNull());
    assertThat(allowances(changes)).hasSize(1);
  }

  @Test
  void anAccountWithoutLinesNeedsNoWork() {
    Changes changes = at(SIXTEENTH);

    assertThat(changes.made()).isEmpty();
    assertThat(changes.renewAt()).isNull();
  }

  @Test
  void aPeriodWasPaidForNothingWhenItsItemEndedBeforeIt() {
    account = prepaid();
    KnownPeriod period = known(MAIN, 1, State.OPEN);

    assertThat(paidForNothing(period)).containsExactly(period);
    runs(MAIN, POCKET_10, JANUARY.minusSeconds(60), JANUARY);
    assertThat(paidForNothing(period)).containsExactly(period);
    runs(MAIN, POCKET_10, JANUARY.minusSeconds(60), JANUARY.plusSeconds(1));
    assertThat(paidForNothing(period)).isEmpty();
    runs(MAIN, POCKET_10, JANUARY.minusSeconds(60), null);
    assertThat(paidForNothing(period)).isEmpty();
  }

  @Test
  void nothingIsGivenBackForAnUnpaidAnUndoneAnotherOrAPostpaidPeriod() {
    account = prepaid();

    assertThat(
            paidForNothing(
                known(MAIN, 1, State.UNPAID),
                known(MAIN, 1, State.VOID),
                known(MAIN, 2, State.OPEN)))
        .isEmpty();
    account = postpaid("200");
    assertThat(paidForNothing(known(MAIN, 1, State.OPEN))).isEmpty();
  }

  @Test
  void anUndonePeriodIsNotOpenedAgain() {
    account = prepaid();
    runs(MAIN, POCKET_10, JANUARY, null);
    at(JANUARY);
    addToTheWallet(new BigDecimal("15"));
    periods.replaceAll(KnownPeriod::undone);

    assertThat(at(JANUARY, true).openings()).isEmpty();
  }

  @Test
  void anItemEndsWithItsLineUnlessItEndedBefore() {
    Item open = new Item(MAIN, Role.MAIN, POCKET_10.versionId(), JANUARY, null);

    assertThat(open.endingBy(FEBRUARY).to()).isEqualTo(FEBRUARY);
    assertThat(open.endingBy(SIXTEENTH).endingBy(FEBRUARY).to()).isEqualTo(SIXTEENTH);
  }

  @Test
  void whatRunsBeforeOrAfterThePeriodOpensNothingInIt() {
    runs(MAIN, FIELD_20, JANUARY.minusSeconds(60), JANUARY);
    runs(OTHER, FIELD_35, MARCH, null);

    Changes changes = at(SIXTEENTH);

    assertThat(changes.openings()).isEmpty();
    assertThat(changes.made()).isEmpty();
  }

  @Test
  void aLineThatEndsWithThePeriodNeedsNoCreditInTheNext() {
    runs(MAIN, FIELD_20, JANUARY, FEBRUARY);

    Changes changes = at(Instant.parse("2027-01-31T12:00:00Z"));

    assertThat(changes.made())
        .extracting(Bucket::kind)
        .containsExactlyInAnyOrder(Kind.CREDIT, Kind.ALLOWANCE);
  }

  private List<KnownPeriod> paidForNothing(KnownPeriod... known) {
    return Arrangement.paidForNothing(
        account, List.of(new Line(LINE, List.copyOf(items))), List.of(known), SIXTEENTH);
  }

  private static KnownPeriod known(UUID item, int month, State state) {
    return new KnownPeriod(
        new Arrangement.PeriodKey(LINE, item, LocalDate.of(2027, month, 1)),
        LocalDate.of(2027, month + 1, 1),
        state);
  }
}
