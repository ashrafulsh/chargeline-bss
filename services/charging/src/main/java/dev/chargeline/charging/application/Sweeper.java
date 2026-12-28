package dev.chargeline.charging.application;

import dev.chargeline.charging.application.SessionEnds.Due;
import dev.chargeline.platform.web.Rounds;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Sweeper {

  private static final Logger LOG = LoggerFactory.getLogger(Sweeper.class);
  private static final int AT_ONCE = 200;

  private final Rounds rounds;
  private final SessionEnds ends;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Counter expired;

  Sweeper(
      Rounds rounds,
      SessionEnds ends,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics) {
    this.rounds = rounds;
    this.ends = ends;
    this.transaction = transaction;
    this.clock = clock;
    this.expired = metrics.counter("cl.sessions.expired");
  }

  public void work() {
    Instant now = clock.instant();
    rounds.<Due>work("silent sessions", after -> some(now, after));
  }

  public void workForOne() {
    Instant now = clock.instant();
    Due last = some(now, null);
    while (last != null) {
      last = some(now, last);
    }
  }

  private Due some(Instant now, Due after) {
    List<Due> due = transaction.execute(status -> ends.due(now, after, AT_ONCE));
    due.forEach(session -> end(session.id(), now));
    return due.isEmpty() ? null : due.getLast();
  }

  private void end(UUID session, Instant now) {
    try {
      if (transaction.execute(status -> ends.expire(session, now))) {
        expired.increment();
      }
    } catch (RuntimeException failed) {
      LOG.warn("Session {} is ended in the next round", session, failed);
    }
  }
}
