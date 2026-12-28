package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Entry.Source;
import dev.chargeline.mediation.application.Suspense.Detail;
import dev.chargeline.mediation.application.Suspense.Group;
import dev.chargeline.mediation.application.Suspense.Item;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.Suspicion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class SuspenseTable {

  private static final String ITEM =
      """
      select s.id, u.code as source, s.file_id, f.file_name, s.reason,
             left(s.raw ->> 'recordId', 64) as record_id,
             left(coalesce(s.fix ->> 'ratingGroup', s.raw ->> 'ratingGroup'), 64) as rating_group,
             left(s.raw ->> 'start', 64) as start, s.units::text as units, s.state, s.attempts,
             s.next_try_at, s.received_at, s.raw, s.fix
        from suspense_record s
        join usage_source u on u.id = s.source_id
        left join usage_file f on f.id = s.file_id
      """;

  private final JdbcClient database;

  SuspenseTable(JdbcClient database) {
    this.database = database;
  }

  List<Item> page(Suspicion reason, UUID before, int size) {
    return database
        .sql(
            ITEM
                + """
                 where s.state in ('OPEN', 'DISCARD_ASKED')
                   and (cast(:reason as text) is null or s.reason = :reason)
                   and (cast(:before as uuid) is null or s.id < :before)
                 order by s.id desc
                 limit :size
                """)
        .param("reason", reason == null ? null : reason.name())
        .param("before", before)
        .param("size", size)
        .query(SuspenseTable::item)
        .list();
  }

  Optional<Detail> read(UUID id) {
    return database
        .sql(ITEM + " where s.id = ?")
        .param(id)
        .query(
            (row, number) ->
                new Detail(
                    item(row, number),
                    Json.MAPPER.readValue(row.getString("raw"), Usage.class),
                    Json.MAPPER.readValue(row.getString("fix"), Fix.class)))
        .optional();
  }

  private static Item item(ResultSet row, int number) throws SQLException {
    return new Item(
        row.getObject("id", UUID.class),
        row.getString("source"),
        row.getObject("file_id", UUID.class),
        row.getString("file_name"),
        Suspicion.valueOf(row.getString("reason")),
        row.getString("record_id"),
        row.getString("rating_group"),
        row.getString("start"),
        row.getString("units"),
        row.getString("state"),
        row.getInt("attempts"),
        moment(row, "next_try_at"),
        moment(row, "received_at"));
  }

  private static Instant moment(ResultSet row, String column) throws SQLException {
    OffsetDateTime at = row.getObject(column, OffsetDateTime.class);
    return at == null ? null : at.toInstant();
  }

  List<Group> groups() {
    return database
        .sql(
            """
            select reason, count(*) as records, min(received_at) as oldest
              from suspense_record
             where state in ('OPEN', 'DISCARD_ASKED')
             group by reason
             order by count(*) desc, reason
             limit ?
            """)
        .param(Suspicion.values().length)
        .query(
            (row, number) ->
                new Group(
                    Suspicion.valueOf(row.getString("reason")),
                    row.getLong("records"),
                    moment(row, "oldest")))
        .list();
  }

  List<UUID> open(Choice choice) {
    return database
        .sql(
            """
            select id from suspense_record
             where state = 'OPEN'
               and (cast(:ids as uuid[]) is null or id = any(:ids))
               and (cast(:reason as text) is null or reason = :reason)
             order by attempts, id
             limit :most
            """)
        .param("ids", choice.array())
        .param("reason", choice.reasonName())
        .param("most", Choice.MOST)
        .query(UUID.class)
        .list();
  }

  List<Entry> locked(List<UUID> ids, Fix fix, Instant dueAt) {
    UUID[] asked = ids.toArray(UUID[]::new);
    database
        .sql(
            """
            select id from usage_source
             where id in (select source_id from suspense_record where id = any(?))
             order by id
               for no key update
            """)
        .param(asked)
        .query(UUID.class)
        .list();
    return database
        .sql(
            """
            select s.id, s.source_id, u.code, u.overlaps_live, s.file_id, s.raw, s.fix, s.reason,
                   s.received_at, s.counted_day
              from suspense_record s
              join usage_source u on u.id = s.source_id
             where s.id = any(:ids) and s.state = 'OPEN'
               and (cast(:due as timestamptz) is null or s.next_try_at <= :due)
             order by s.id
               for update of s
            """)
        .param("ids", asked)
        .param("due", dueAt == null ? null : Timestamp.from(dueAt))
        .query(
            (row, number) ->
                new Entry(
                    row.getObject("id", UUID.class),
                    new Source(
                        row.getObject("source_id", UUID.class),
                        row.getString("code"),
                        row.getBoolean("overlaps_live")),
                    row.getObject("file_id", UUID.class),
                    Json.MAPPER.readValue(row.getString("raw"), Usage.class),
                    Json.MAPPER.readValue(row.getString("fix"), Fix.class).then(fix),
                    Suspicion.valueOf(row.getString("reason")),
                    moment(row, "received_at"),
                    row.getObject("counted_day", LocalDate.class)))
        .list();
  }

  List<UUID> due(Instant now) {
    return database
        .sql(
            """
            select id from suspense_record
             where state = 'OPEN' and next_try_at <= ?
             order by next_try_at
             limit ?
            """)
        .params(Timestamp.from(now), UsageFiles.CHUNK)
        .query(UUID.class)
        .list();
  }
}
