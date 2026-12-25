package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BucketInvariantIT extends ChargingTest {

  @Test
  void noStatementCanUseMoreThanThereIs() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    topUp(account, "10.00");

    for (String change :
        List.of(
            "used = 10.000001",
            "reserved = 10.000001",
            "used = 5, reserved = 5.000001",
            "granted = -0.000001")) {
      assertThatThrownBy(
              () ->
                  owner().update("update bucket set " + change + " where account_id = ?", account))
          .hasStackTraceContaining("bucket_not_overspent");
    }
    assertThatThrownBy(
            () -> owner().update("update bucket set used = -1 where account_id = ?", account))
        .hasStackTraceContaining("bucket_not_negative");
    assertThat(wallet(account)).isEqualByComparingTo("10");
  }

  @Test
  void theServiceMayNotRewriteWhatWasBooked() {
    itIs(SIXTEENTH);
    UUID account = account("PREPAID");
    topUp(account, "10.00");

    for (String change :
        List.of(
            "update balance_entry set d_granted = 11",
            "delete from balance_entry",
            "delete from bucket",
            "update bucket set role = 'LIMIT'",
            "update bucket set account_id = id",
            "update charge set net = 0",
            "delete from charge",
            "delete from allowance_period")) {
      assertThatThrownBy(() -> inside(() -> database.sql(change).update()))
          .as(change)
          .hasStackTraceContaining("permission denied");
    }
  }
}
