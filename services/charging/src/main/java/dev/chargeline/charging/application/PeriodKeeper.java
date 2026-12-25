package dev.chargeline.charging.application;

import dev.chargeline.charging.application.PeriodTable.Due;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class PeriodKeeper {

  private static final Logger LOG = LoggerFactory.getLogger(PeriodKeeper.class);
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int AT_ONCE = 200;

  private final TenantDirectory operators;
  private final PeriodTable table;
  private final Periods periods;
  private final TransactionTemplate transaction;
  private final Clock clock;

  PeriodKeeper(
      TenantDirectory operators,
      PeriodTable table,
      Periods periods,
      TransactionTemplate transaction,
      Clock clock) {
    this.operators = operators;
    this.table = table;
    this.periods = periods;
    this.transaction = transaction;
    this.clock = clock;
  }

  public void work() {
    Instant now = clock.instant();
    Map<UUID, Due> places = new HashMap<>();
    boolean isMore = true;
    while (isMore) {
      isMore = false;
      for (Optional<UUID> operator = operators.after(BEFORE_ALL);
          operator.isPresent();
          operator = operators.after(operator.get())) {
        UUID one = operator.get();
        try {
          Due last = TenantContext.call(one, () -> some(now, places.get(one)));
          if (last != null) {
            places.put(one, last);
            isMore = true;
          }
        } catch (RuntimeException failed) {
          LOG.error("The periods of operator {} wait for the next round", one, failed);
        }
      }
    }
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
