package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Entry.Source;
import dev.chargeline.mediation.application.Volume.Stored;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class FileTable {

  record Work(
      UUID id,
      Source source,
      String format,
      byte[] sha256,
      long sequence,
      String state,
      int lastChunk,
      Instant receivedAt) {

    boolean isFinished() {
      return state.equals("DONE") || state.equals("REJECTED");
    }

    boolean isChecked() {
      return state.equals("PROCESSING");
    }
  }

  private final JdbcClient database;

  FileTable(JdbcClient database) {
    this.database = database;
  }

  Optional<RuntimeException> inTheWay(UUID source, String format, byte[] sha256, long sequence) {
    return database
        .sql(
            """
            select (select id from usage_file where sha256 = :sha256) as same,
                   exists (select from usage_file
                            where source_id = :source and file_seq = :sequence
                              and state <> 'REJECTED') as is_used,
                   (select format from usage_source where id = :source) as format
            """)
        .param("sha256", sha256)
        .param("source", source)
        .param("sequence", sequence)
        .query(
            (row, number) -> {
              UUID same = row.getObject("same", UUID.class);
              if (same != null) {
                return new MediationRefused(Reason.FILE_ALREADY_RECEIVED, same);
              }
              if (!format.equals(row.getString("format"))) {
                return new FileRefused(FileRefused.Reason.FILE_FORMAT_WRONG, 1);
              }
              return row.getBoolean("is_used")
                  ? new MediationRefused(Reason.FILE_SEQUENCE_USED)
                  : null;
            })
        .optional()
        .map(RuntimeException.class::cast);
  }

  void insert(
      UUID id, UUID source, String name, Stored stored, long sequence, String person, Instant now) {
    database
        .sql(
            """
            insert into usage_file (id, tenant_id, source_id, file_name, sha256, size_bytes,
              file_seq, uploaded_by, received_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """)
        .params(
            id,
            TenantContext.require(),
            source,
            name,
            stored.sha256(),
            stored.size(),
            sequence,
            person,
            Timestamp.from(now))
        .update();
  }

  void moveSequence(UUID source, long sequence, Instant now) {
    database
        .sql("select move_sequence(?, ?, ?)::text")
        .params(source, sequence, Timestamp.from(now))
        .query()
        .singleRow();
  }

  Optional<Work> work(UUID id) {
    return database
        .sql(
            """
            select f.id, f.source_id, s.code, s.overlaps_live, s.format, f.sha256, f.file_seq,
                   f.state, f.last_chunk, f.received_at
              from usage_file f join usage_source s on s.id = f.source_id
             where f.id = ?
            """)
        .param(id)
        .query(FileTable::work)
        .optional();
  }

  private static Work work(ResultSet row, int number) throws SQLException {
    return new Work(
        row.getObject("id", UUID.class),
        new Source(
            row.getObject("source_id", UUID.class),
            row.getString("code"),
            row.getBoolean("overlaps_live")),
        row.getString("format"),
        row.getBytes("sha256"),
        row.getLong("file_seq"),
        row.getString("state"),
        row.getInt("last_chunk"),
        row.getObject("received_at", OffsetDateTime.class).toInstant());
  }

  void isChecked(UUID id, long records) {
    database
        .sql(
            """
            update usage_file set state = 'PROCESSING', record_count = ?
             where id = ? and state = 'RECEIVED'
            """)
        .params(records, id)
        .update();
  }

  boolean startChunk(Work work, int chunk) {
    return database
            .sql(
                """
                with source as (
                  select id from usage_source where id = ? for no key update)
                update usage_file f set last_chunk = ?
                  from source
                 where f.id = ? and f.source_id = source.id and f.state = 'PROCESSING'
                   and f.last_chunk = ?
                """)
            .params(work.source().id(), chunk, work.id(), chunk - 1)
            .update()
        == 1;
  }

  void isDone(UUID id, Instant now) {
    database
        .sql(
            """
            update usage_file set state = 'DONE', finished_at = ?
             where id = ? and state = 'PROCESSING'
            """)
        .params(Timestamp.from(now), id)
        .update();
  }

  boolean reject(Work work, FileRefused why, long records, Instant now) {
    boolean isRejected =
        database
                .sql(
                    """
                    update usage_file
                       set state = 'REJECTED', finished_at = :now, reject_reason = :reason,
                           reject_line = :line, received_count = :records,
                           rejected_count = :records
                     where id = :id and state = 'RECEIVED'
                    """)
                .param("now", Timestamp.from(now))
                .param("reason", why.reason().name())
                .param("line", why.line())
                .param("records", records)
                .param("id", work.id())
                .update()
            == 1;
    if (isRejected) {
      LocalDate day = LocalDate.ofInstant(work.receivedAt(), ZoneOffset.UTC);
      database
          .sql(
              """
              with gap as (
                insert into file_gap (tenant_id, source_id, from_seq, to_seq, opened_at)
                values (:tenant, :source, :sequence, :sequence, :now))
              select add_counts('[]', cast(:days as jsonb))::text
              """)
          .param("tenant", TenantContext.require())
          .param("source", work.source().id())
          .param("sequence", work.sequence())
          .param("now", Timestamp.from(now))
          .param(
              "days",
              Json.text(
                  List.of(
                      Map.of(
                          "sourceId",
                          work.source().id(),
                          "day",
                          day,
                          "accepted",
                          0,
                          "duplicate",
                          0,
                          "suspended",
                          0,
                          "rejected",
                          records))))
          .query()
          .singleRow();
    }
    return isRejected;
  }
}
