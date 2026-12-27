package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.BalanceChange;
import dev.chargeline.charging.domain.BalanceChange.State;
import dev.chargeline.charging.domain.BalanceChange.Why;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BalanceChanges {

  public record Wish(UUID account, UUID bucket, String amount, Why reason, String note) {}

  private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,15}(\\.[0-9]{1,6})?");
  private static final int LONGEST_NOTE = 500;
  private static final String ROW =
      """
      select jsonb_build_object(
               'id', r.id, 'accountId', r.account_id,
               'customerId', a.customer_id, 'bucketId', r.bucket_id,
               'line', coalesce(l.msisdn, l.access_ref), 'offer', o.name,
               'bucketKind', b.kind, 'unit', b.unit, 'currency', a.currency,
               'amount', r.amount::text, 'reasonCode', r.reason_code, 'note', r.note,
               'state', r.state, 'requestedBy', r.requested_by, 'requestedAt', r.requested_at,
               'decidedBy', r.decided_by, 'decidedAt', r.decided_at)
        from balance_change_request r
        join bucket b on b.tenant_id = r.tenant_id and b.id = r.bucket_id
        join charging_account a on a.tenant_id = r.tenant_id and a.id = r.account_id
        left join charged_subscription l
          on l.tenant_id = b.tenant_id and l.id = b.subscription_id
        left join lateral (
             select p.content ->> 'name' as name
               from charged_subscription s
              cross join jsonb_array_elements(s.items) i
               join price_plan_snapshot p
                 on p.tenant_id = s.tenant_id
                and p.offering_version_id = (i ->> 'offeringVersionId')::uuid
              where b.source = 'PERIOD'
                and s.tenant_id = b.tenant_id
                and s.account_id = b.account_id
                and i ->> 'itemId' = split_part(b.source_ref, ':', 1)
              limit 1) o on true
      """;

  private final BalanceBook book;
  private final Periods periods;
  private final Notices notices;
  private final Charges charges;
  private final BalanceScreen screen;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;

  BalanceChanges(
      BalanceBook book,
      Periods periods,
      Notices notices,
      Charges charges,
      BalanceScreen screen,
      JdbcClient database,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock) {
    this.book = book;
    this.periods = periods;
    this.notices = notices;
    this.charges = charges;
    this.screen = screen;
    this.database = database;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
  }

  public BalanceChange request(Wish wish, String person) {
    if (!AMOUNT.matcher(wish.amount()).matches()) {
      throw new ChargingRefused(Reason.AMOUNT_UNREADABLE);
    }
    String note = wish.note() == null ? "" : wish.note().strip();
    if (note.isEmpty() || note.length() > LONGEST_NOTE) {
      throw new ChargingRefused(Reason.NOTE_INVALID);
    }
    return transaction.execute(status -> requested(wish, note, person));
  }

  public BalanceChange approve(UUID id, String person) {
    return transaction.execute(status -> approved(id, person));
  }

  public BalanceChange reject(UUID id, String person) {
    return transaction.execute(
        status -> {
          BalanceChange change = one(id);
          accountOf(change);
          return decided(one(id), State.REJECTED, person);
        });
  }

  public List<BalanceChange> page(State state, UUID after, int size) {
    return transaction.execute(
        status ->
            database
                .sql(
                    ROW
                        + """
                          where (cast(:state as text) is null or r.state = :state)
                            and (cast(:after as uuid) is null or r.id > :after)
                          order by r.id
                          limit :size
                          """)
                .param("state", state == null ? null : state.name())
                .param("after", after)
                .param("size", size)
                .query(String.class)
                .list()
                .stream()
                .map(BalanceChanges::read)
                .toList());
  }

  private BalanceChange requested(Wish wish, String note, String person) {
    Account account =
        book.look(wish.account()).orElseThrow(() -> new ChargingRefused(Reason.ACCOUNT_UNKNOWN));
    Instant now = clock.instant();
    Bucket bucket =
        living(account, wish.bucket(), now)
            .orElseThrow(() -> new ChargingRefused(Reason.BUCKET_UNKNOWN));
    BigDecimal amount = new BigDecimal(wish.amount());
    BalanceChange.check(account, bucket, amount);
    UUID id = Uuid7.at(now);
    database
        .sql(
            """
            insert into balance_change_request
              (id, tenant_id, account_id, bucket_id, amount, reason_code, note, requested_by,
               requested_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """)
        .params(
            id,
            TenantContext.require(),
            account.id(),
            bucket.id(),
            amount,
            wish.reason().name(),
            note,
            person,
            Timestamp.from(now))
        .update();
    BalanceChange made = one(id);
    audit.record(
        Change.of("balance-change.request", "balance-change", id.toString())
            .to(facts(made))
            .because(note));
    return made;
  }

  private BalanceChange approved(UUID id, String person) {
    Account account = accountOf(one(id));
    BalanceChange change = one(id);
    change.mayBeDecidedBy(person);
    Instant now = clock.instant();
    Bucket bucket =
        living(account, change.bucketId(), now)
            .orElseThrow(() -> new ChargingRefused(Reason.BUCKET_ENDED));
    BalanceChange.check(account, bucket, change.amount());
    BalanceChange approved = decided(change, State.APPROVED, person);
    book.post(
        List.of(
            Movement.granted(
                bucket.id(),
                Movement.Kind.MANUAL,
                change.amount(),
                Movement.RefType.REQUEST,
                id.toString())));
    if (bucket.kind() == Bucket.Kind.WALLET) {
      charges.walletChanged(
          account, Uuid7.at(now), Charges.MoneyIn.MANUAL, id.toString(), change.amount());
      periods.arrange(account, change.amount().signum() > 0);
    } else if (change.amount().signum() > 0) {
      notices.moneyCame(account.id());
    }
    screen.forgetAfterwards(account.id());
    return approved;
  }

  private BalanceChange decided(BalanceChange change, State state, String person) {
    change.mayBeDecidedBy(person);
    database
        .sql(
            """
            update balance_change_request
               set state = ?, decided_by = ?, decided_at = ?
             where id = ?
            """)
        .params(state.name(), person, Timestamp.from(clock.instant()), change.id())
        .update();
    BalanceChange after = one(change.id());
    audit.record(
        Change.of(
                state == State.APPROVED ? "balance-change.approve" : "balance-change.reject",
                "balance-change",
                change.id().toString())
            .from(facts(change))
            .to(facts(after))
            .because(change.note()));
    return after;
  }

  private Account accountOf(BalanceChange change) {
    return book.lockAtOnce(change.accountId()).orElseThrow();
  }

  private Optional<Bucket> living(Account account, UUID bucket, Instant now) {
    return book.living(account, now).stream()
        .filter(found -> found.id().equals(bucket))
        .findFirst();
  }

  private BalanceChange one(UUID id) {
    return database
        .sql(ROW + " where r.id = ?")
        .param(id)
        .query(String.class)
        .optional()
        .map(BalanceChanges::read)
        .orElseThrow(() -> new ChargingRefused(Reason.CHANGE_UNKNOWN));
  }

  private static BalanceChange read(String row) {
    return Json.MAPPER.readValue(row, BalanceChange.class);
  }

  private static Map<String, Object> facts(BalanceChange change) {
    Map<String, Object> facts = new HashMap<>();
    facts.put("account", change.accountId());
    facts.put("balance", change.bucketKind().name());
    facts.put("unit", change.unit().name());
    facts.put("amount", change.amount().toPlainString());
    facts.put("reasonCode", change.reasonCode().name());
    facts.put("state", change.state().name());
    facts.put("requestedBy", change.requestedBy());
    facts.put("decidedBy", change.decidedBy());
    return facts;
  }
}
