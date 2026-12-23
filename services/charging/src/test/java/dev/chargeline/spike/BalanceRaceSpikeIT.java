package dev.chargeline.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import dev.chargeline.platform.test.LocalServices;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BalanceRaceSpikeIT {

  private static final long BUCKET = 15_728_640;
  private static final long ASKED = 10_485_760;
  private static final int THREADS = 64;
  private static final int ROUNDS = 20;

  private final HikariDataSource dataSource =
      BalanceSchema.pool(
          LocalServices.postgres().url("charging"),
          LocalServices.postgres().password("charging_owner"),
          24,
          30,
          10_000);
  private final BalanceSchema schema = new BalanceSchema(dataSource);

  @BeforeEach
  void createTables() {
    schema.create();
  }

  @AfterEach
  void dropTables() {
    schema.drop();
    dataSource.close();
  }

  @Test
  void noDoubleSpend() throws InterruptedException {
    schema.allowOverspending();
    AccountCharging charging =
        new AccountCharging(dataSource, BalanceSchema.TENANT, Clock.systemUTC());

    for (int round = 0; round < ROUNDS; round++) {
      UUID accountId = schema.account(BUCKET);
      Race race = race(charging, accountId);

      assertThat(race.failures()).isEmpty();
      assertThat(race.granted()).isEqualTo(BUCKET);
      assertThat(schema.reserved(accountId)).isEqualTo(BUCKET);
    }
    assertThat(schema.broken()).isEmpty();
  }

  @Test
  void usageCountsOnceWhenSessionsSettleTogetherAndRepeatTheirCalls() throws InterruptedException {
    AccountCharging charging =
        new AccountCharging(dataSource, BalanceSchema.TENANT, Clock.systemUTC());
    long part = BUCKET / THREADS;
    long allSessions = BUCKET / 2;

    for (int round = 0; round < ROUNDS; round++) {
      UUID accountId = schema.account(BUCKET);
      List<UUID> sessions = Stream.generate(UUID::randomUUID).limit(THREADS / 2).toList();
      List<UUID> twice = Stream.concat(sessions.stream(), sessions.stream()).toList();

      assertThat(atOnce(charging, accountId, sessions, 0, Call.Kind.CREATE, 0, part))
          .isEqualTo(new Race(allSessions, List.of()));
      assertThat(atOnce(charging, accountId, twice, 1, Call.Kind.UPDATE, part, part))
          .isEqualTo(new Race(2 * allSessions, List.of()));
      assertThat(schema.reserved(accountId)).isEqualTo(allSessions);
      assertThat(atOnce(charging, accountId, twice, 2, Call.Kind.RELEASE, part, 0))
          .isEqualTo(new Race(0, List.of()));
      assertThat(schema.reserved(accountId)).isZero();
      assertThat(schema.used(accountId)).isEqualTo(BUCKET);
    }
    assertThat(schema.broken()).isEmpty();
  }

  @Test
  void controlWithoutLockFails() throws InterruptedException {
    schema.allowOverspending();
    schema.forgetTheLock();
    AccountCharging charging =
        new AccountCharging(dataSource, BalanceSchema.TENANT, Clock.systemUTC());
    long mostGranted = 0;

    for (int round = 0; round < ROUNDS && mostGranted <= BUCKET; round++) {
      mostGranted = race(charging, schema.account(BUCKET)).granted();
    }

    assertThat(mostGranted).isGreaterThan(BUCKET);
    assertThat(schema.broken()).anyMatch(line -> line.endsWith("overspent"));
  }

  @Test
  void tableCheckStopsTheSpendWhenTheLockIsForgotten() throws InterruptedException {
    schema.forgetTheLock();
    AccountCharging charging =
        new AccountCharging(dataSource, BalanceSchema.TENANT, Clock.systemUTC());
    List<Exception> failures = new ArrayList<>();

    for (int round = 0; round < ROUNDS && failures.isEmpty(); round++) {
      Race race = race(charging, schema.account(BUCKET));
      assertThat(race.granted()).isLessThanOrEqualTo(BUCKET);
      failures.addAll(race.failures());
    }

    assertThat(failures)
        .isNotEmpty()
        .allSatisfy(failure -> assertThat(failure).hasMessageContaining("bucket_not_overspent"));
    assertThat(schema.broken()).isEmpty();
  }

  private static Race race(AccountCharging charging, UUID accountId) throws InterruptedException {
    List<UUID> sessions = Stream.generate(UUID::randomUUID).limit(THREADS).toList();
    Race opened = atOnce(charging, accountId, sessions, 0, Call.Kind.CREATE, 0, 0);
    assertThat(opened).isEqualTo(new Race(0, List.of()));
    return atOnce(charging, accountId, sessions, 1, Call.Kind.UPDATE, 0, ASKED);
  }

  private static Race atOnce(
      AccountCharging charging,
      UUID accountId,
      List<UUID> sessions,
      long sequence,
      Call.Kind kind,
      long used,
      long asked)
      throws InterruptedException {
    Instant callerTime = Instant.now();
    List<Callable<Long>> calls =
        sessions.stream()
            .map(id -> new Call(accountId, id, sequence, kind, used, asked, callerTime))
            .map(call -> (Callable<Long>) () -> charging.handle(call))
            .toList();
    long granted = 0;
    List<Exception> failures = new ArrayList<>();
    try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
      for (Future<Long> answer : threads.invokeAll(calls)) {
        try {
          granted += answer.get();
        } catch (ExecutionException failure) {
          failures.add((Exception) failure.getCause());
        }
      }
    }
    return new Race(granted, failures);
  }

  private record Race(long granted, List<Exception> failures) {}
}
