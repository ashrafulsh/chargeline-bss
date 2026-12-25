package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Stock.Imported;
import dev.chargeline.commerce.application.Stock.Kept;
import dev.chargeline.commerce.domain.StockFile.Card;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class StockTable {

  enum Kind {
    NUMBER("msisdn", "number", "coalesce(k.reserved_until, k.quarantine_until)"),
    SIM("sim_card", "iccid", "k.reserved_until");

    private final String table;
    private final String name;
    private final String until;

    Kind(String table, String name, String until) {
      this.table = table;
      this.name = name;
      this.until = until;
    }
  }

  record Counts(Map<String, Long> lines, Map<String, Long> numbers) {}

  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int MOST_FAULTS = 100;

  private final JdbcClient database;

  StockTable(JdbcClient database) {
    this.database = database;
  }

  List<Kept> page(Kind kind, String state, String ending, UUID after, int size) {
    String place = ending == null ? kind.name : "reversed";
    return database
        .sql(
            """
            select k.id, k.%1$s as name, k.state, %2$s as until, s.id as line
              from %3$s k
              left join subscription s
                on s.tenant_id = k.tenant_id and s.%3$s_id = k.id
               and s.state not in ('TERMINATED', 'CANCELLED')
             where k.%4$s > (select coalesce(max(last.%4$s), '') from %3$s last where last.id = :after)
               %5$s %6$s
             order by k.%4$s
             limit :size
            """
                .formatted(
                    kind.name,
                    kind.until,
                    kind.table,
                    place,
                    state == null ? "" : "and k.state = :state",
                    ending == null
                        ? ""
                        : "and k.reversed >= reverse(:ending) and k.reversed < reverse(:ending) || ':'"))
        .param("after", after == null ? BEFORE_ALL : after)
        .param("state", state)
        .param("ending", ending)
        .param("size", size)
        .query(StockTable::kept)
        .list();
  }

  List<Kept> reserve(String number, Instant until, String person, Instant now) {
    return database
        .sql(
            """
            update msisdn
               set state = 'RESERVED', reserved_until = :until, reserved_by = :person
             where number = :number
               and (state = 'AVAILABLE'
                    or (state = 'RESERVED' and (reserved_until <= :now or reserved_by = :person)))
            returning id, number as name, state, reserved_until as until, cast(null as uuid) as line
            """)
        .param("until", Timestamp.from(until))
        .param("person", person)
        .param("number", number)
        .param("now", Timestamp.from(now))
        .query(StockTable::kept)
        .optional()
        .map(List::of)
        .orElseGet(List::of);
  }

  List<Kept> reserve(int count, Instant until, String person, Instant now) {
    return database
        .sql(
            """
            with free as (
              select id, 1 as turn from msisdn
               where state = 'AVAILABLE'
               order by number
               limit :count
               for update skip locked
            ), stale as (
              select id, 2 as turn from msisdn
               where state = 'RESERVED' and reserved_until <= :now
               order by reserved_until
               limit :count
               for update skip locked
            ), picked as (
              select id from (select * from free union all select * from stale) either
               order by turn
               limit :count
            ), held as (
              update msisdn m
                 set state = 'RESERVED', reserved_until = :until, reserved_by = :person
                from picked
               where m.id = picked.id
              returning m.id, m.number, m.state, m.reserved_until
            )
            select id, number as name, state, reserved_until as until, cast(null as uuid) as line
              from held
             order by number
             limit :count
            """)
        .param("count", count)
        .param("until", Timestamp.from(until))
        .param("person", person)
        .param("now", Timestamp.from(now))
        .query(StockTable::kept)
        .list();
  }

  boolean assign(Kind kind, UUID id, String holder) {
    return database
            .sql(
                """
                update %s set state = 'ASSIGNED', reserved_until = null, reserved_by = null
                 where id = ? and state = 'RESERVED' and reserved_by = ?
                """
                    .formatted(kind.table))
            .params(id, holder)
            .update()
        == 1;
  }

  boolean assignFree(Kind kind, UUID id, String person, Instant now) {
    return database
            .sql(
                """
                update %s set state = 'ASSIGNED', reserved_until = null, reserved_by = null
                 where id = ?
                   and (state = 'AVAILABLE'
                        or (state = 'RESERVED' and (reserved_until <= ? or reserved_by = ?)))
                """
                    .formatted(kind.table))
            .params(id, Timestamp.from(now), person)
            .update()
        == 1;
  }

  Set<UUID> hold(
      Kind kind,
      Set<UUID> before,
      Set<UUID> wanted,
      String order,
      String person,
      Instant until,
      Instant now) {
    return database
        .sql(
            """
            with ids as (
              select cast(jsonb_array_elements_text(cast(:wanted as jsonb)) as uuid) as id
            ), touched as (
              select id from %1$s
               where id = any (array(
                       select id from ids
                       union
                       select cast(jsonb_array_elements_text(cast(:before as jsonb)) as uuid)))
               order by id
                 for no key update
            ), given_back as (
              update %1$s k set state = 'AVAILABLE', reserved_until = null, reserved_by = null
                from touched
               where k.id = touched.id and k.state = 'RESERVED' and k.reserved_by = :order
                 and k.id not in (select id from ids)
            ), held as (
              update %1$s k set state = 'RESERVED', reserved_until = :until, reserved_by = :order
                from touched
               where k.id = touched.id and k.id in (select id from ids)
                 and (k.state = 'AVAILABLE'
                      or (k.state = 'RESERVED'
                          and (k.reserved_until <= :now or k.reserved_by in (:order, :person))))
              returning k.id
            )
            select id from held
            """
                .formatted(kind.table))
        .param("wanted", OfferTable.JSON.writeValueAsString(wanted))
        .param("before", OfferTable.JSON.writeValueAsString(before))
        .param("order", order)
        .param("person", person)
        .param("until", Timestamp.from(until))
        .param("now", Timestamp.from(now))
        .query(UUID.class)
        .set();
  }

  Set<UUID> keep(Kind kind, Set<UUID> wanted, String order, Instant now) {
    return database
        .sql(
            """
            with kept as (
              select id from %1$s
               where id = any (
                       array(select cast(jsonb_array_elements_text(cast(:wanted as jsonb)) as uuid)))
                 and state = 'RESERVED' and reserved_by = :order and reserved_until > :now
               order by id
                 for no key update
            )
            update %1$s k set reserved_until = null from kept where k.id = kept.id returning k.id
            """
                .formatted(kind.table))
        .param("wanted", OfferTable.JSON.writeValueAsString(wanted))
        .param("order", order)
        .param("now", Timestamp.from(now))
        .query(UUID.class)
        .set();
  }

  void leave(UUID number, UUID sim, Instant quarantineUntil) {
    database
        .sql(
            """
            with card as (
              update sim_card
                 set state = case when cast(:until as timestamptz) is null
                                  then 'AVAILABLE' else 'RETIRED' end,
                     reserved_until = null, reserved_by = null
               where id = :sim
            )
            update msisdn
               set state = case when cast(:until as timestamptz) is null
                                then 'AVAILABLE' else 'QUARANTINE' end,
                   quarantine_until = :until, reserved_until = null, reserved_by = null
             where id = :number
            """)
        .param("until", quarantineUntil == null ? null : Timestamp.from(quarantineUntil))
        .param("sim", sim)
        .param("number", number)
        .update();
  }

  void freeWhatIsOver(Instant now) {
    database
        .sql(
            """
            with rested as (
              update msisdn set state = 'AVAILABLE', quarantine_until = null
               where state = 'QUARANTINE' and quarantine_until <= :now
            ), cards as (
              update sim_card set state = 'AVAILABLE', reserved_until = null, reserved_by = null
               where state = 'RESERVED' and reserved_until <= :now
            )
            update msisdn set state = 'AVAILABLE', reserved_until = null, reserved_by = null
             where state = 'RESERVED' and reserved_until <= :now
            """)
        .param("now", Timestamp.from(now))
        .update();
  }

  Imported addNumbers(List<String> numbers) {
    int added =
        database
            .sql(
                """
                insert into msisdn (id, tenant_id, number)
                select uuidv7(), ?, number
                  from jsonb_array_elements_text(cast(? as jsonb)) as wanted (number)
                on conflict (tenant_id, number) do nothing
                """)
            .params(TenantContext.require(), OfferTable.JSON.writeValueAsString(numbers))
            .update();
    return new Imported(added, numbers.size() - added);
  }

  Imported addCards(List<Card> cards) {
    int added =
        database
            .sql(
                """
                insert into sim_card (id, tenant_id, iccid, supi)
                select uuidv7(), ?, iccid, supi
                  from jsonb_to_recordset(cast(? as jsonb)) as wanted (iccid text, supi text)
                on conflict do nothing
                """)
            .params(TenantContext.require(), OfferTable.JSON.writeValueAsString(cards))
            .update();
    return new Imported(added, cards.size() - added);
  }

  List<Integer> placesThatDiffer(List<Card> cards) {
    return database
        .sql(
            """
            select cast(w.place as int)
              from rows from (
                     jsonb_to_recordset(cast(? as jsonb)) as (iccid text, supi text)
                   ) with ordinality as w (iccid, supi, place)
             where not exists (
                     select 1 from sim_card s where s.iccid = w.iccid and s.supi = w.supi)
             order by w.place
             limit ?
            """)
        .params(OfferTable.JSON.writeValueAsString(cards), MOST_FAULTS)
        .query(Integer.class)
        .list();
  }

  Counts counts() {
    Map<String, Long> lines = new HashMap<>();
    Map<String, Long> numbers = new HashMap<>();
    database
        .sql(
            """
            select 'line' as what, state, count(*) as size from subscription group by state
            union all
            select 'number', state, count(*) from msisdn group by state
             limit 20
            """)
        .query(
            row -> {
              (row.getString("what").equals("line") ? lines : numbers)
                  .put(row.getString("state"), row.getLong("size"));
            });
    return new Counts(lines, numbers);
  }

  private static Kept kept(ResultSet row, int number) throws SQLException {
    Timestamp until = row.getTimestamp("until");
    return new Kept(
        row.getObject("id", UUID.class),
        row.getString("name"),
        row.getString("state"),
        until == null ? null : until.toInstant(),
        row.getObject("line", UUID.class));
  }
}
