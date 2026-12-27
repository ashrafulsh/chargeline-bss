package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UnfundedUsage {

  public record Search(LocalDate from, LocalDate to, Unpaid reason) {}

  public record Place(Instant at, UUID id) {}

  public record Entry(
      UUID id,
      Instant at,
      Unpaid reason,
      int ratingGroup,
      BigDecimal units,
      BigDecimal listValue,
      String currency,
      UUID accountId,
      UUID customerId) {}

  private static final String AFTER_THE_LAST = "9999-12-31T00:00:00Z";

  private final JdbcClient database;
  private final TransactionTemplate transaction;

  UnfundedUsage(JdbcClient database, TransactionTemplate transaction) {
    this.database = database;
    this.transaction = transaction;
  }

  public List<Entry> page(Search search, Place last, int size) {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    with here as (
                      select zone, currency from tenant
                       where id = current_setting('app.tenant_id')::uuid
                    ), days as (
                      select coalesce(cast(:from as date)::timestamp at time zone zone,
                               '-infinity') as first,
                             coalesce((cast(:to as date) + 1)::timestamp at time zone zone,
                               'infinity') as past
                        from here
                    )
                    select jsonb_build_object(
                             'id', u.id, 'at', u.at, 'reason', u.reason,
                             'ratingGroup', u.rating_group, 'units', u.units::text,
                             'listValue', u.value_at_list::text,
                             'currency', coalesce(a.currency, (select currency from here)),
                             'accountId', u.account_id, 'customerId', a.customer_id)
                      from unfunded_usage u
                      left join charging_account a on a.id = u.account_id
                     where u.at >= (select first from days) and u.at < (select past from days)
                       and (u.at, u.id) < (cast(:at as timestamptz), :last)
                       and (cast(:reason as text) is null or u.reason = :reason)
                     order by u.at desc, u.id desc
                     limit :size
                    """)
                .param("from", search.from())
                .param("to", search.to())
                .param("at", last == null ? AFTER_THE_LAST : last.at().toString())
                .param("last", last == null ? new UUID(-1, -1) : last.id())
                .param("reason", search.reason() == null ? null : search.reason().name())
                .param("size", size)
                .query(String.class)
                .list()
                .stream()
                .map(row -> Json.MAPPER.readValue(row, Entry.class))
                .toList());
  }
}
