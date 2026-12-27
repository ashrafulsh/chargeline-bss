package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Purchases {

  public enum State {
    CHARGED,
    CANCELLED
  }

  public record Wish(UUID item, UUID account, UUID line, UUID offer) {}

  public record Purchase(UUID orderItemId, UUID accountId, State state, UUID chargeId) {}

  private final BalanceBook book;
  private final Plans plans;
  private final PeriodTable lines;
  private final Periods periods;
  private final Notices notices;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;

  Purchases(
      BalanceBook book,
      Plans plans,
      PeriodTable lines,
      Periods periods,
      Notices notices,
      JdbcClient database,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock) {
    this.book = book;
    this.plans = plans;
    this.lines = lines;
    this.periods = periods;
    this.notices = notices;
    this.database = database;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
  }

  public Purchase buy(Wish wish) {
    return transaction.execute(status -> bought(wish));
  }

  public Purchase cancel(UUID item, UUID account, UUID line) {
    return transaction.execute(status -> cancelled(item, account, line));
  }

  private Purchase bought(Wish wish) {
    Account account =
        book.lockAtOnce(wish.account()).orElseThrow(() -> new ChargingRefused(Reason.NOT_ARRIVED));
    Optional<Purchase> earlier = purchase(wish.item());
    if (earlier.isPresent()) {
      if (earlier.get().state() == State.CANCELLED) {
        throw new ChargingRefused(Reason.PURCHASE_CANCELLED);
      }
      return earlier.get();
    }
    if (!account.isPrepaid()
        || lines.accountOf(wish.line()).filter(owner -> !owner.equals(account.id())).isPresent()) {
      throw new ChargingRefused(Reason.PURCHASE_NOT_POSSIBLE);
    }
    Plan plan =
        plans
            .among(List.of(wish.offer()))
            .apply(wish.offer())
            .orElseThrow(() -> new ChargingRefused(Reason.NOT_ARRIVED));
    Price price =
        plan.fixed(PriceKind.ONE_TIME)
            .orElseThrow(() -> new ChargingRefused(Reason.PURCHASE_NOT_POSSIBLE));
    Instant now = clock.instant();
    Bucket wallet = book.wallet(account, now);
    if (wallet.free().compareTo(price.gross()) < 0) {
      throw new ChargingRefused(Reason.WALLET_INSUFFICIENT);
    }
    Charge charge =
        Charge.purchase(Uuid7.at(now), wish.item(), account, wish.line(), plan, price, now);
    book.pay(account, wallet.id(), List.of(charge));
    insert(wish.item(), account.id(), wish.line(), charge);
    audit.record(
        Change.of("purchase.charge", "purchase", wish.item().toString())
            .to(
                Map.of(
                    "account",
                    account.id(),
                    "offer",
                    plan.code(),
                    "gross",
                    price.gross().toPlainString(),
                    "currency",
                    account.currency())));
    return new Purchase(wish.item(), account.id(), State.CHARGED, charge.id());
  }

  private Purchase cancelled(UUID item, UUID accountId, UUID line) {
    Optional<Account> account = book.lockAtOnce(accountId);
    Purchase earlier = purchase(item).orElse(null);
    if (earlier == null) {
      insert(item, accountId, line, null);
      told(item, "NONE");
      return new Purchase(item, accountId, State.CANCELLED, null);
    }
    if (earlier.state() == State.CANCELLED) {
      return earlier;
    }
    if (!earlier.accountId().equals(accountId)) {
      throw new ChargingRefused(Reason.PURCHASE_NOT_POSSIBLE);
    }
    Account payer = account.orElseThrow();
    if (book.reverse(payer, Charge.Source.PURCHASE, List.of(item.toString())).isEmpty()) {
      throw new IllegalStateException("the charge of purchase " + item + " is not there");
    }
    database
        .sql("update purchase set state = 'CANCELLED' where order_item_id = ?")
        .param(item)
        .update();
    periods.arrange(payer, true);
    notices.moneyCame(payer.id());
    told(item, State.CHARGED.name());
    return new Purchase(item, accountId, State.CANCELLED, earlier.chargeId());
  }

  private void told(UUID item, String before) {
    audit.record(
        Change.of("purchase.cancel", "purchase", item.toString())
            .from(Map.of("state", before))
            .to(Map.of("state", State.CANCELLED.name())));
  }

  private Optional<Purchase> purchase(UUID item) {
    return database
        .sql(
            """
            select order_item_id, account_id, state, charge_id
              from purchase
             where order_item_id = ?
            """)
        .param(item)
        .query(Purchase.class)
        .optional();
  }

  private void insert(UUID item, UUID account, UUID line, Charge charge) {
    database
        .sql(
            """
            insert into purchase
              (order_item_id, tenant_id, account_id, subscription_id, state, charge_id, event_end)
            values (?, ?, ?, ?, ?, ?, cast(? as timestamptz))
            """)
        .params(
            item,
            TenantContext.require(),
            account,
            line,
            (charge == null ? State.CANCELLED : State.CHARGED).name(),
            charge == null ? null : charge.id(),
            charge == null ? null : Timestamp.from(charge.eventEnd()))
        .update();
  }
}
