package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class FileList {

  public record Gap(long from, long to, Instant openedAt) {}

  public record UsageSource(
      UUID id,
      String code,
      String format,
      boolean isActive,
      boolean overlapsLive,
      Long lastSequence,
      Instant lastFileAt,
      int expectedEveryMinutes,
      boolean isSilent,
      List<Gap> gaps) {}

  public record UsageFile(
      UUID id,
      String source,
      String name,
      String sha256,
      long size,
      long sequence,
      String state,
      Long records,
      long received,
      long accepted,
      long duplicate,
      long suspended,
      long rejected,
      String rejectReason,
      Long rejectLine,
      String uploadedBy,
      Instant receivedAt,
      Instant finishedAt) {}

  private record GapOf(UUID source, Gap gap) {}

  static final int SILENT_AFTER_INTERVALS = 2;
  private static final int MOST_SOURCES = 200;
  private static final int MOST_GAPS = 1000;

  private static final String FILES =
      """
      select f.*, s.code from usage_file f join usage_source s on s.id = f.source_id
      """;

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Clock clock;

  FileList(JdbcClient database, TransactionTemplate transaction, Clock clock) {
    this.database = database;
    this.transaction = transaction;
    this.clock = clock;
  }

  public List<UsageSource> sources() {
    return transaction.execute(
        status -> {
          Map<UUID, List<Gap>> gaps =
              gaps().stream()
                  .collect(
                      Collectors.groupingBy(
                          GapOf::source, Collectors.mapping(GapOf::gap, Collectors.toList())));
          Instant now = clock.instant();
          return database
              .sql("select * from usage_source order by code limit ?")
              .param(MOST_SOURCES)
              .query((row, number) -> source(row, gaps, now))
              .list();
        });
  }

  private List<GapOf> gaps() {
    return database
        .sql(
            """
            select source_id, from_seq, to_seq, opened_at from file_gap
             order by source_id, from_seq limit ?
            """)
        .param(MOST_GAPS)
        .query(
            (row, number) ->
                new GapOf(
                    row.getObject("source_id", UUID.class),
                    new Gap(
                        row.getLong("from_seq"), row.getLong("to_seq"), moment(row, "opened_at"))))
        .list();
  }

  private static UsageSource source(ResultSet row, Map<UUID, List<Gap>> gaps, Instant now)
      throws SQLException {
    UUID id = row.getObject("id", UUID.class);
    boolean isActive = row.getString("state").equals("ACTIVE");
    int minutes = row.getInt("expected_every_minutes");
    Instant lastFileAt = moment(row, "last_file_at");
    Instant heardAt = lastFileAt == null ? moment(row, "created_at") : lastFileAt;
    return new UsageSource(
        id,
        row.getString("code"),
        row.getString("format"),
        isActive,
        row.getBoolean("overlaps_live"),
        number(row, "last_file_seq"),
        lastFileAt,
        minutes,
        isActive
            && heardAt.isBefore(
                now.minus(Duration.ofMinutes((long) SILENT_AFTER_INTERVALS * minutes))),
        gaps.getOrDefault(id, List.of()));
  }

  public List<UsageFile> page(String source, UUID before, int size) {
    return transaction.execute(
        status ->
            database
                .sql(
                    FILES
                        + """
                         where (cast(:source as text) is null or s.code = :source)
                           and (cast(:before as uuid) is null or f.id < :before)
                         order by f.id desc
                         limit :size
                        """)
                .param("source", source)
                .param("before", before)
                .param("size", size)
                .query(FileList::file)
                .list());
  }

  public UsageFile read(UUID id) {
    return transaction.execute(
        status ->
            database
                .sql(FILES + " where f.id = ?")
                .param(id)
                .query(FileList::file)
                .optional()
                .orElseThrow(() -> new MediationRefused(Reason.FILE_UNKNOWN)));
  }

  private static UsageFile file(ResultSet row, int number) throws SQLException {
    return new UsageFile(
        row.getObject("id", UUID.class),
        row.getString("code"),
        row.getString("file_name"),
        HexFormat.of().formatHex(row.getBytes("sha256")),
        row.getLong("size_bytes"),
        row.getLong("file_seq"),
        row.getString("state"),
        number(row, "record_count"),
        row.getLong("received_count"),
        row.getLong("accepted_count"),
        row.getLong("duplicate_count"),
        row.getLong("suspended_count"),
        row.getLong("rejected_count"),
        row.getString("reject_reason"),
        number(row, "reject_line"),
        row.getString("uploaded_by"),
        moment(row, "received_at"),
        moment(row, "finished_at"));
  }

  private static Long number(ResultSet row, String column) throws SQLException {
    long value = row.getLong(column);
    return row.wasNull() ? null : value;
  }

  private static Instant moment(ResultSet row, String column) throws SQLException {
    OffsetDateTime at = row.getObject(column, OffsetDateTime.class);
    return at == null ? null : at.toInstant();
  }
}
