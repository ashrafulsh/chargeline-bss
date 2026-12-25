package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.AccountTerms;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CycleDay;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class AccountTable {

  record Operator(String currency, String zone) {}

  record Lines(boolean living, boolean everActive) {}

  static final String WHOLE_ACCOUNT =
      """
      jsonb_build_object(
        'id', a.id, 'customerId', a.customer_id, 'customerName', c.display_name,
        'version', a.row_version, 'number', a.number, 'kind', a.kind, 'currency', a.currency,
        'zone', a.zone, 'cycleDay', a.cycle_day, 'nextCycleDay', a.next_cycle_day,
        'nextCycleFrom', a.next_cycle_from, 'cycleFrom', a.cycle_from, 'paymentTermsDays', a.payment_terms_days,
        'creditLimit', trim_scale(a.credit_limit), 'segment', a.segment, 'risk', a.risk,
        'state', a.state, 'openedAt', a.opened_at, 'closedAt', a.closed_at)
      """;
  private static final String FROM_ACCOUNT =
      """
       from billing_account a
       join customer c on c.tenant_id = a.tenant_id and c.id = a.customer_id
      """;

  private final JdbcClient database;

  AccountTable(JdbcClient database) {
    this.database = database;
  }

  Operator operator() {
    return database
        .sql("select currency, zone from tenant where id = ?")
        .param(TenantContext.require())
        .query(Operator.class)
        .single();
  }

  Optional<BillingAccount> account(UUID id) {
    return database
        .sql("select " + WHOLE_ACCOUNT + FROM_ACCOUNT + " where a.id = ?")
        .param(id)
        .query(String.class)
        .optional()
        .map(AccountTable::account);
  }

  Optional<BillingAccount> accountToChange(UUID id) {
    return database
        .sql("select id from billing_account where id = ? for no key update")
        .param(id)
        .query(UUID.class)
        .optional()
        .flatMap(this::account);
  }

  Lines lines(UUID account) {
    return database
        .sql(
            """
            select coalesce(bool_or(state not in ('TERMINATED', 'CANCELLED')), false)
                     or exists (
                       select 1
                         from product_order r
                         join product_order_item i
                           on i.tenant_id = r.tenant_id and i.order_id = r.id
                        where r.billing_account_id = :account and r.state in %s
                          and i.action = 'ADD' and i.subscription_id is null and i.state = 'OPEN') as living,
                   coalesce(bool_or(activated_at is not null), false) as ever_active
              from subscription
             where billing_account_id = :account
            """
                .formatted(OrderTable.OPEN))
        .param("account", account)
        .query(Lines.class)
        .single();
  }

  List<BillingAccount> page(UUID after, int size) {
    return database
        .sql("select " + WHOLE_ACCOUNT + FROM_ACCOUNT + " where a.id > ? order by a.id limit ?")
        .params(after == null ? new UUID(0, 0) : after, size)
        .query(String.class)
        .list()
        .stream()
        .map(AccountTable::account)
        .toList();
  }

  void insert(UUID id, UUID customer, AccountTerms terms, Instant now) {
    database
        .sql(
            """
            with series as (
              insert into account_series as s (tenant_id, prefix, next_no)
              select t.id, t.number_prefix || :series, 2 from tenant t where t.id = :tenant
              on conflict (tenant_id, prefix) do update set next_no = s.next_no + 1
              returning s.prefix, s.next_no - 1 as no
            )
            insert into billing_account
              (id, tenant_id, customer_id, number, kind, currency, zone, cycle_day,
               payment_terms_days, credit_limit, segment, risk, opened_at)
            select :id, t.id, :customer,
                   series.prefix || lpad(series.no::text, greatest(5, length(series.no::text)), '0'),
                   :kind, t.currency, t.zone, :cycleDay, :paymentTerms, :creditLimit, :segment,
                   :risk, :now
              from series
              join tenant t on t.id = :tenant
            """)
        .param("series", terms.segment() == CustomerSegment.CONSUMER ? "-1" : "-2")
        .param("tenant", TenantContext.require())
        .param("id", id)
        .param("customer", customer)
        .param("kind", terms.kind().name())
        .param("cycleDay", terms.cycleDay())
        .param("paymentTerms", terms.paymentTermsDays())
        .param("creditLimit", terms.creditLimit())
        .param("segment", terms.segment().name())
        .param("risk", terms.risk().name())
        .param("now", Timestamp.from(now))
        .update();
  }

  void save(UUID id, AccountTerms terms, CycleDay cycle, AccountState state, Instant now) {
    database
        .sql(
            """
            update billing_account
               set row_version = row_version + 1,
                   cycle_from =
                     case when cycle_day = :cycleDay then cycle_from else next_cycle_from end,
                   cycle_day = :cycleDay,
                   next_cycle_day = :nextCycleDay, next_cycle_from = :nextCycleFrom,
                   payment_terms_days = :paymentTerms, credit_limit = :creditLimit,
                   segment = :segment, risk = :risk, state = :state,
                   closed_at = case when :state = 'CLOSED' then cast(:now as timestamptz) end
             where id = :id
            """)
        .param("cycleDay", cycle.day())
        .param("nextCycleDay", cycle.next())
        .param("nextCycleFrom", cycle.nextFrom())
        .param("paymentTerms", terms.paymentTermsDays())
        .param("creditLimit", terms.creditLimit())
        .param("segment", terms.segment().name())
        .param("risk", terms.risk().name())
        .param("state", state.name())
        .param("now", Timestamp.from(now))
        .param("id", id)
        .update();
  }

  List<BillingAccount> renamed(UUID customer) {
    return database
        .sql(
            """
            with a as (
              update billing_account set row_version = row_version + 1
               where customer_id = ?
              returning *
            )
            select %s from a join customer c on c.tenant_id = a.tenant_id and c.id = a.customer_id
             order by a.number
             limit 1000
            """
                .formatted(WHOLE_ACCOUNT))
        .param(customer)
        .query(String.class)
        .list()
        .stream()
        .map(AccountTable::account)
        .toList();
  }

  private static BillingAccount account(String json) {
    return OfferTable.JSON.readValue(json, BillingAccount.class);
  }
}
