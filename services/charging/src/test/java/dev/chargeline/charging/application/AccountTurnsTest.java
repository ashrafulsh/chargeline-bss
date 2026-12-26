package dev.chargeline.charging.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Client;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.core.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

class AccountTurnsTest {

  private static final UUID OPERATOR = UUID.randomUUID();

  private final AccountTurns turns = new AccountTurns();

  @Test
  void eightSessionsOfOneAccountWorkAtOnceAndTheNinthWaits() throws Exception {
    UUID account = UUID.fromString("0197a000-0000-7000-8000-000000000001");
    UUID other = UUID.fromString("0197a000-0000-7000-8000-000000000002");
    CountDownLatch working = new CountDownLatch(8);
    CountDownLatch end = new CountDownLatch(1);
    try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int call = 0; call < 8; call++) {
        UsageReport report = learned(account);
        calls.submit(
            () ->
                inTurn(
                    report,
                    () -> {
                      working.countDown();
                      end.await();
                      return true;
                    }));
      }
      working.await();

      assertThatThrownBy(() -> inTurn(learned(account), () -> true))
          .isInstanceOf(CannotAcquireLockException.class);
      assertThat(inTurn(learned(other), () -> true)).isTrue();

      end.countDown();
    }
    assertThat(inTurn(learned(account), () -> true)).isTrue();
  }

  @Test
  void aCallThatFailsGivesItsTurnBack() {
    UsageReport report = learned(UUID.randomUUID());
    for (int call = 0; call < 20; call++) {
      assertThatThrownBy(
              () ->
                  inTurn(
                      report,
                      () -> {
                        throw new IllegalStateException("broken");
                      }))
          .hasMessage("broken");
    }
  }

  private UsageReport learned(UUID account) {
    UUID session = UUID.randomUUID();
    UsageReport report =
        new UsageReport(
            Kind.UPDATE,
            session,
            new Client("smf", true, null),
            null,
            2,
            Instant.EPOCH,
            false,
            null,
            null,
            List.of(),
            Set.of());
    TenantContext.call(
        OPERATOR,
        () -> {
          turns.learn(report, session, account);
          return null;
        });
    return report;
  }

  private interface Work {
    boolean run() throws InterruptedException;
  }

  private boolean inTurn(UsageReport report, Work work) {
    return TenantContext.call(
        OPERATOR,
        () ->
            turns.inTurn(
                report,
                () -> {
                  try {
                    return work.run();
                  } catch (InterruptedException stopped) {
                    throw new IllegalStateException(stopped);
                  }
                }));
  }
}
