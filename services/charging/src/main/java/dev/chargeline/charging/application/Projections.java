package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.LineChange;
import dev.chargeline.platform.core.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Projections {

  public record AccountFact(
      UUID accountId,
      UUID customerId,
      long version,
      Account.Kind kind,
      String currency,
      String zone,
      int cycleDay,
      Integer nextCycleDay,
      LocalDate nextCycleFrom,
      LocalDate cycleFrom,
      BigDecimal creditLimit,
      String state) {}

  public record AccountChange(UUID accountId, boolean closed) {}

  public record LineFact(
      UUID subscriptionId,
      UUID accountId,
      long version,
      String state,
      boolean suspended,
      String restriction,
      String supi,
      String msisdn,
      String accessRef,
      Instant terminateAt,
      List<Item> items) {

    LineFact withItsEnd() {
      return terminateAt == null || !state.equals("PENDING_TERMINATE")
          ? this
          : new LineFact(
              subscriptionId,
              accountId,
              version,
              state,
              suspended,
              restriction,
              supi,
              msisdn,
              accessRef,
              terminateAt,
              items.stream().map(item -> item.endingBy(terminateAt)).toList());
    }
  }

  private static final String ACCOUNTS =
      """
      with stored as (
      insert into charging_account as a (id, tenant_id, customer_id, kind, currency, zone,
        cycle_day, next_cycle_day, next_cycle_from, cycle_from, credit_limit, status, source_version)
      select "accountId", :tenant, "customerId", kind, currency, zone, "cycleDay", "nextCycleDay",
        "nextCycleFrom", "cycleFrom", "creditLimit", state, version
      from jsonb_to_recordset(cast(:facts as jsonb)) as fact (
        "accountId" uuid, "customerId" uuid, version bigint, kind text, currency text, zone text,
        "cycleDay" int, "nextCycleDay" int, "nextCycleFrom" date, "cycleFrom" date,
        "creditLimit" numeric, state text)
      on conflict (tenant_id, id) do update
        set customer_id = excluded.customer_id, cycle_day = excluded.cycle_day,
            next_cycle_day = excluded.next_cycle_day, next_cycle_from = excluded.next_cycle_from,
            cycle_from = excluded.cycle_from, credit_limit = excluded.credit_limit,
            status = excluded.status, source_version = excluded.source_version
        where excluded.source_version > a.source_version
      returning new.id, new.status = 'CLOSED' and old.status <> 'CLOSED' as closed)
      select coalesce(jsonb_agg(jsonb_build_object(
               'accountId', id, 'closed', coalesce(closed, false))), '[]')
        from stored
      """;

  private static final String LINES =
      """
      with stored as (
      insert into charged_subscription as s (id, tenant_id, account_id, supi, msisdn, access_ref,
        state, suspended, restriction, items, source_version)
      select "subscriptionId", :tenant, "accountId", supi, msisdn, "accessRef", state, suspended,
        restriction, items, version
      from jsonb_to_recordset(cast(:facts as jsonb)) as fact (
        "subscriptionId" uuid, "accountId" uuid, version bigint, state text, suspended boolean,
        restriction text, supi text, msisdn text, "accessRef" text, items jsonb)
      on conflict (tenant_id, id) do update
        set supi = excluded.supi, msisdn = excluded.msisdn, access_ref = excluded.access_ref,
            state = excluded.state, suspended = excluded.suspended,
            restriction = excluded.restriction, items = excluded.items,
            source_version = excluded.source_version
        where excluded.source_version > s.source_version
      returning new.account_id, new.id, line_state(old) as before, line_state(new) as after)
      select coalesce(jsonb_agg(jsonb_build_object(
               'accountId', account_id, 'lineId', id, 'before', before, 'after', after)), '[]')
        from stored
      """;

  private final JdbcClient database;

  Projections(JdbcClient database) {
    this.database = database;
  }

  public List<AccountChange> accounts(List<AccountFact> facts) {
    return apply(
        ACCOUNTS,
        newest(
            facts.stream()
                .sorted(Comparator.comparing(fact -> fact.accountId().toString()))
                .toList(),
            AccountFact::accountId,
            AccountFact::version),
        AccountChange[].class);
  }

  public List<LineChange> lines(List<LineFact> facts) {
    return apply(
        LINES,
        newest(
            facts.stream().map(LineFact::withItsEnd).toList(),
            LineFact::subscriptionId,
            LineFact::version),
        LineChange[].class);
  }

  private <C> List<C> apply(String upsert, Collection<?> facts, Class<C[]> changes) {
    if (facts.isEmpty()) {
      return List.of();
    }
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql(upsert)
                .param("tenant", TenantContext.require())
                .param("facts", Json.text(facts))
                .query(String.class)
                .single(),
            changes));
  }

  private static <F> Collection<F> newest(
      List<F> facts, Function<F, UUID> id, Function<F, Long> version) {
    Map<UUID, F> newest = new LinkedHashMap<>();
    for (F fact : facts) {
      F before = newest.get(id.apply(fact));
      if (before == null || version.apply(before) < version.apply(fact)) {
        newest.remove(id.apply(fact));
        newest.put(id.apply(fact), fact);
      }
    }
    return newest.values();
  }
}
