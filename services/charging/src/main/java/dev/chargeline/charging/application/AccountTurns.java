package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.platform.core.TenantContext;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;

@Component
class AccountTurns {

  private record Name(UUID operator, Object sessionOrSubscriber) {}

  private static final int AT_ONCE = 8;
  private static final int PATIENCE_MILLIS = 100;
  private static final int MOST_NAMES = 50_000;

  private final List<Semaphore> turns =
      Stream.generate(() -> new Semaphore(AT_ONCE)).limit(1024).toList();
  private final Map<Name, UUID> accounts =
      Collections.synchronizedMap(
          new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Name, UUID> eldest) {
              return size() > MOST_NAMES;
            }
          });

  <T> T inTurn(UsageReport report, Supplier<T> work) {
    Name name = name(report.session() == null ? report.subscriber() : report.session());
    UUID account = accounts.get(name);
    Semaphore turn =
        turns.get(Math.floorMod((account == null ? name : account).hashCode() * 31, turns.size()));
    if (!isFree(turn)) {
      throw new CannotAcquireLockException("too many calls of one account at once");
    }
    try {
      return work.get();
    } finally {
      turn.release();
    }
  }

  void learn(UsageReport report, UUID session, UUID account) {
    accounts.put(name(session), account);
    if (report.subscriber() != null && report.session() == null) {
      accounts.put(name(report.subscriber()), account);
    }
  }

  private static Name name(Object sessionOrSubscriber) {
    return new Name(TenantContext.require(), sessionOrSubscriber);
  }

  private static boolean isFree(Semaphore turn) {
    try {
      return turn.tryAcquire(PATIENCE_MILLIS, TimeUnit.MILLISECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
