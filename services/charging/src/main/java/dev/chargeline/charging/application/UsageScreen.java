package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UsageScreen {

  public record Search(UUID account, UUID customer, LocalDate from, LocalDate to) {}

  public record Place(Instant at, UUID id) {}

  private static final String AFTER_THE_LAST = "9999-12-31T00:00:00Z";

  private final BalanceBook book;
  private final JdbcClient database;
  private final TransactionTemplate transaction;

  UsageScreen(BalanceBook book, JdbcClient database, TransactionTemplate transaction) {
    this.book = book;
    this.database = database;
    this.transaction = transaction;
  }

  public List<UsageView> page(Search search, Place last, int size) {
    return transaction.execute(
        status -> {
          book.look(search.account())
              .filter(
                  found ->
                      search.customer() == null || search.customer().equals(found.customerId()))
              .orElseThrow(() -> new ChargingRefused(Reason.ACCOUNT_UNKNOWN));
          return database
              .sql(
                  """
                  with days as (
                    select coalesce(cast(:from as date)::timestamp at time zone zone,
                             '-infinity') as first,
                           coalesce((cast(:to as date) + 1)::timestamp at time zone zone,
                             'infinity') as past
                      from charging_account
                     where id = :account
                  )
                  select usage_row(c)::text
                    from charge c
                   where c.account_id = :account
                     and c.rating_group is not null
                     and c.event_end >= (select first from days)
                     and c.event_end < (select past from days)
                     and c.event_end <= cast(:at as timestamptz)
                     and (c.event_end < cast(:at as timestamptz) or c.id > :last)
                   order by c.event_end desc, c.id
                   limit :size
                  """)
              .param("account", search.account())
              .param("from", search.from())
              .param("to", search.to())
              .param("at", last == null ? AFTER_THE_LAST : last.at().toString())
              .param("last", last == null ? new UUID(0, 0) : last.id())
              .param("size", size)
              .query(String.class)
              .list()
              .stream()
              .map(UsageScreen::read)
              .toList();
        });
  }

  UsageView one(UUID charge) {
    return read(
        database
            .sql("select usage_row(c)::text from charge c where c.id = ?")
            .param(charge)
            .query(String.class)
            .single());
  }

  private static UsageView read(String row) {
    return Json.MAPPER.readValue(row, UsageView.class);
  }
}
