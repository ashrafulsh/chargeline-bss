package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.Charge.Part;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Corrections {

  private static final int LONGEST_REASON = 500;

  private final BalanceBook book;
  private final Charges charges;
  private final Periods periods;
  private final Notices notices;
  private final BalanceScreen screen;
  private final UsageScreen usage;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;

  Corrections(
      BalanceBook book,
      Charges charges,
      Periods periods,
      Notices notices,
      BalanceScreen screen,
      UsageScreen usage,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock) {
    this.book = book;
    this.charges = charges;
    this.periods = periods;
    this.notices = notices;
    this.screen = screen;
    this.usage = usage;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
  }

  public UsageView reverse(UUID id, String reason) {
    String why = reason(reason);
    return transaction.execute(status -> reversed(id, why));
  }

  static String reason(String given) {
    String reason = given == null ? "" : given.strip();
    if (reason.isEmpty() || reason.length() > LONGEST_REASON) {
      throw new ChargingRefused(Reason.NOTE_INVALID);
    }
    return reason;
  }

  private UsageView reversed(UUID id, String reason) {
    UUID owner =
        charges.one(id).orElseThrow(() -> new ChargingRefused(Reason.CHARGE_UNKNOWN)).accountId();
    Account account = book.lockAtOnce(owner).orElseThrow();
    Charge charge = charges.one(id).orElseThrow();
    if (!charge.isUsage()) {
      throw new ChargingRefused(Reason.CHARGE_NOT_USAGE);
    }
    if (charges.isReversed(charge)) {
      throw new ChargingRefused(Reason.CHARGE_REVERSED);
    }
    Instant now = clock.instant();
    List<Movement> back = charge.givingBack();
    Set<UUID> open =
        book.stillUsed(back.stream().map(Movement::bucketId).toList(), now.minus(Bucket.USED_LATE));
    book.post(back.stream().filter(one -> open.contains(one.bucketId())).toList());
    Charge reversal = charge.reversed(Uuid7.at(now), reason);
    charges.record(account, List.of(reversal));
    audit.record(
        Change.of("charge.reverse", "charge", id.toString())
            .to(
                Map.of(
                    "account", account.id(),
                    "reversal", reversal.id(),
                    "net", reversal.net().toPlainString(),
                    "units", reversal.units().toPlainString()))
            .because(reason));
    if (charge.explanation().parts().stream().anyMatch(part -> part.kind() == Part.Kind.WALLET)) {
      periods.arrange(account, true);
    }
    notices.moneyCame(account.id());
    screen.forgetAfterwards(account.id());
    return usage.one(reversal.id());
  }
}
