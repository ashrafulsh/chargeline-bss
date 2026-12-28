package dev.chargeline.charging.application;

import dev.chargeline.charging.application.PeriodTable.Due;
import dev.chargeline.platform.web.Rounds;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class PeriodKeeper {

  private static final Logger LOG = LoggerFactory.getLogger(PeriodKeeper.class);
  private static final int AT_ONCE = 200;

  private final Rounds rounds;
  private final PeriodTable table;
  private final Periods periods;
  private final TransactionTemplate transaction;
  private final Clock clock;

  PeriodKeeper(
      Rounds rounds,
      PeriodTable table,
      Periods periods,
      TransactionTemplate transaction,
      Clock clock) {
    this.rounds = rounds;
    this.table = table;
    this.periods = periods;
    this.transaction = transaction;
    this.clock = clock;
  }

  public void work() {
    Instant now = clock.instant();
    rounds.<Due>work("periods", after -> some(now, after));
  }

  public void workForOne() {
    Instant now = clock.instant();
    Due last = some(now, null);
    while (last != null) {
      last = some(now, last);
    }
  }

  private Due some(Instant now, Due after) {
    List<Due> due = transaction.execute(status -> table.due(now, after, AT_ONCE));
    due.forEach(account -> renew(account.id()));
    return due.isEmpty() ? null : due.getLast();
  }

  private void renew(UUID account) {
    try {
      transaction.executeWithoutResult(status -> periods.arrange(account));
    } catch (RuntimeException failed) {
      LOG.error("Account {} is renewed in the next round", account, failed);
    }
  }
}
