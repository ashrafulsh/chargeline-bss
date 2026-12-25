package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.charging.application.BalanceBook;
import dev.chargeline.charging.application.BookCheck;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.charging.domain.Movement.Kind;
import dev.chargeline.charging.domain.Movement.RefType;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class BookIT extends ChargingTest {

  private static final long SEED = 11;
  private static final int OPERATIONS = 5_000;

  @Autowired private BalanceBook book;
  @Autowired private BookCheck check;
  @Autowired private MeterRegistry metrics;

  @Test
  void aLimitMayBePassedByUseButNeverByANewReservation() {
    itIs(SIXTEENTH);
    UUID account = account("POSTPAID");
    line(account, main(plan("20.00", 5120), SIXTEENTH));
    UUID credit = bucket(account, "CREDIT");

    move(credit, "0", "190", "0");
    move(credit, "0", "0", "10");
    assertThatThrownBy(() -> move(credit, "0", "0", "0.000001"))
        .isInstanceOf(BalanceBook.LimitReached.class);
    move(credit, "0", "15", "-10");
    assertThat(numbers(credit)).isEqualTo("200.000000 205.000000 0.000000");
    assertThatThrownBy(() -> move(credit, "0", "0", "0.000001"))
        .isInstanceOf(BalanceBook.LimitReached.class);

    owner().update("update bucket set lifted_at = now() where id = ?", credit);
    move(credit, "0", "0", "3");
    assertThat(numbers(credit)).isEqualTo("200.000000 205.000000 3.000000");
    everythingAddsUp();
  }

  @Test
  void aFundingBucketIsPassedByNeither() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    topUp(account, "10.00");
    UUID wallet = bucket(account, "WALLET");

    assertThatThrownBy(() -> move(wallet, "0", "10.000001", "0"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> move(wallet, "0", "0", "10.000001"))
        .isInstanceOf(DataIntegrityViolationException.class);
    move(wallet, "0", "4", "6");
    assertThat(numbers(wallet)).isEqualTo("10.000000 4.000000 6.000000");
  }

  @Test
  void theSameReferenceMovesABucketOnce() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    UUID wallet = bucket(account, "WALLET");
    Movement credit =
        Movement.granted(wallet, Kind.MANUAL, BigDecimal.ONE, RefType.REQUEST, "request 1");

    assertThat(inside(() -> book.post(List.of(credit)))).isEqualTo(1);
    assertThat(inside(() -> book.post(List.of(credit)))).isZero();

    assertThat(wallet(account)).isEqualByComparingTo("1");
  }

  @Test
  void theEntriesAlwaysAddUpToTheBucket() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    topUp(account, "50.00");
    UUID wallet = bucket(account, "WALLET");
    Random random = new Random(SEED);
    int refused = 0;

    for (int part = 0; part < OPERATIONS / 100; part++) {
      for (int number = 0; number < 100; number++) {
        BigDecimal granted = BigDecimal.valueOf(random.nextInt(-3_000_000, 3_000_000), 6);
        BigDecimal used = BigDecimal.valueOf(random.nextInt(-3_000_000, 4_000_000), 6);
        BigDecimal reserved = BigDecimal.valueOf(random.nextInt(-3_000_000, 4_000_000), 6);
        try {
          move(wallet, granted.toPlainString(), used.toPlainString(), reserved.toPlainString());
        } catch (DataIntegrityViolationException tooMuch) {
          refused++;
        }
      }
      everythingAddsUp();
    }

    assertThat(refused).isBetween(100, OPERATIONS - 100);
    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from balance_entry where bucket_id = ?", Long.class, wallet))
        .isEqualTo(OPERATIONS - refused + 1);
  }

  @Test
  void theCheckFindsABucketThatWasChangedByHand() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    topUp(account, "10.00");
    owner().update("update bucket set granted = 11 where account_id = ?", account);

    assertThat(
            inside(
                () ->
                    database.sql("select fault from verify_buckets()").query(String.class).list()))
        .containsExactly("the entries do not add up to the bucket");
    check.work();
    assertThat(faults()).isGreaterThanOrEqualTo(1);
    owner().update("update bucket set granted = 10 where account_id = ?", account);
    double broken = faults();
    check.work();
    assertThat(faults()).isEqualTo(broken - 1);
  }

  private double faults() {
    return metrics.get("cl.bucket.faults").tag("what", "balances").gauge().value();
  }

  private void move(UUID bucket, String granted, String used, String reserved) {
    doInside(
        () ->
            book.post(
                List.of(
                    new Movement(
                        bucket,
                        Kind.SETTLE,
                        new BigDecimal(granted),
                        new BigDecimal(used),
                        new BigDecimal(reserved),
                        RefType.RESERVATION,
                        UUID.randomUUID().toString()))));
  }

  private static UUID bucket(UUID account, String kind) {
    return owner()
        .queryForObject(
            "select id from bucket where account_id = ? and kind = ?", UUID.class, account, kind);
  }

  private static String numbers(UUID bucket) {
    return owner()
        .queryForObject(
            "select granted || ' ' || used || ' ' || reserved from bucket where id = ?",
            String.class,
            bucket);
  }
}
