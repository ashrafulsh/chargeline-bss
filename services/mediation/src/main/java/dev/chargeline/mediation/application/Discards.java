package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.web.Rounds;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Discards {

  public enum State {
    OPEN,
    APPROVED,
    REJECTED,
    EXPIRED
  }

  public record Contents(
      Map<String, Long> reasons, Map<String, Long> sources, LocalDate from, LocalDate to) {}

  public record Request(
      UUID id,
      String note,
      int records,
      BigDecimal units,
      Contents contents,
      State state,
      String requestedBy,
      Instant requestedAt,
      String decidedBy,
      Instant decidedAt) {}

  private record Chosen(int records, BigDecimal units, UUID[] ids, String contents) {}

  private static final Duration OPEN_FOR = Duration.ofDays(7);
  private static final int LONGEST_NOTE = 500;
  private static final int AT_ONCE = 100;

  private static final String CHOSEN =
      """
      with chosen as (
        select id, reason, source_id, units, counted_day
          from suspense_record
         where state = 'OPEN'
           and (cast(:ids as uuid[]) is null or id = any(:ids))
           and (cast(:reason as text) is null or reason = :reason)
         order by id
         limit :most
           for update)
      select count(*)::int as records, coalesce(sum(units), 0) as units, array_agg(id) as ids,
             jsonb_build_object(
               'reasons', (select jsonb_object_agg(reason, records)
                             from (select reason, count(*) as records from chosen group by 1) r),
               'sources', (select jsonb_object_agg(code, records)
                             from (select u.code, count(*) as records
                                     from chosen c join usage_source u on u.id = c.source_id
                                    group by 1) s),
               'from', min(counted_day), 'to', max(counted_day))::text as contents
        from chosen
      """;

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Rounds rounds;
  private final Clock clock;

  Discards(
      JdbcClient database,
      TransactionTemplate transaction,
      Audit audit,
      Rounds rounds,
      Clock clock) {
    this.database = database;
    this.transaction = transaction;
    this.audit = audit;
    this.rounds = rounds;
    this.clock = clock;
  }

  public Request ask(Choice choice, String note, String person) {
    if (note == null || note.isBlank() || note.length() > LONGEST_NOTE) {
      throw new MediationRefused(Reason.NOTE_INVALID);
    }
    return transaction.execute(status -> asked(choice, note.strip(), person));
  }

  private Request asked(Choice choice, String note, String person) {
    Chosen chosen =
        database
            .sql(CHOSEN)
            .param("ids", choice.array())
            .param("reason", choice.reasonName())
            .param("most", Choice.MOST)
            .query(
                (row, number) ->
                    new Chosen(
                        row.getInt("records"),
                        row.getBigDecimal("units"),
                        row.getArray("ids") == null
                            ? null
                            : (UUID[]) row.getArray("ids").getArray(),
                        row.getString("contents")))
            .single();
    if (chosen.records() == 0) {
      throw new MediationRefused(Reason.NOTHING_CHOSEN);
    }
    Instant now = clock.instant();
    UUID id = Uuid7.at(now);
    database
        .sql(
            """
            with asked as (
              insert into suspense_discard_request (id, tenant_id, reason, note, record_count,
                units_total, contents, requested_by, requested_at)
              values (:id, :tenant, :reason, :note, :records, :units, cast(:contents as jsonb),
                :person, :now)
              returning id)
            update suspense_record s
               set state = 'DISCARD_ASKED', discard_request_id = asked.id
              from asked
             where s.id = any(:ids)
            """)
        .param("id", id)
        .param("tenant", TenantContext.require())
        .param("reason", choice.reasonName())
        .param("note", note)
        .param("records", chosen.records())
        .param("units", chosen.units())
        .param("contents", chosen.contents())
        .param("person", person)
        .param("now", Timestamp.from(now))
        .param("ids", chosen.ids())
        .update();
    audit.record(
        Change.of("suspense.discard.request", "discard-request", id.toString())
            .because(note)
            .to(Map.of("records", chosen.records(), "units", chosen.units())));
    return read(id);
  }

  public List<Request> page(State state, UUID before, int size) {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select * from suspense_discard_request
                     where (cast(:state as text) is null or state = :state)
                       and (cast(:before as uuid) is null or id < :before)
                     order by id desc
                     limit :size
                    """)
                .param("state", state == null ? null : state.name())
                .param("before", before)
                .param("size", size)
                .query(Discards::request)
                .list());
  }

  public Request decide(UUID id, boolean isApproved, String person) {
    return transaction.execute(
        status -> {
          Request request =
              database
                  .sql("select * from suspense_discard_request where id = ? for update")
                  .param(id)
                  .query(Discards::request)
                  .optional()
                  .orElseThrow(() -> new MediationRefused(Reason.REQUEST_UNKNOWN));
          if (request.requestedBy().equals(person)) {
            throw new MediationRefused(Reason.FOUR_EYES);
          }
          Instant now = clock.instant();
          if (request.state() != State.OPEN
              || !request.requestedAt().isAfter(now.minus(OPEN_FOR))) {
            throw new MediationRefused(Reason.REQUEST_DECIDED);
          }
          end(id, isApproved ? State.APPROVED : State.REJECTED, person, now);
          return read(id);
        });
  }

  private void end(UUID id, State state, String person, Instant now) {
    boolean isGone = state == State.APPROVED;
    database
        .sql(
            """
            with decided as (
              update suspense_discard_request
                 set state = :state, decided_by = :person, decided_at = :now
               where id = :id and state = 'OPEN'
              returning id)
            update suspense_record s
               set state = case when :gone then 'DISCARDED' else 'OPEN' end,
                   discard_request_id = case when :gone then s.discard_request_id end,
                   decided_by = case when :gone then :person end
              from decided
             where s.discard_request_id = decided.id
            """)
        .param("state", state.name())
        .param("person", person)
        .param("now", Timestamp.from(now))
        .param("id", id)
        .param("gone", isGone)
        .update();
    audit.record(
        Change.of("suspense.discard." + words(state), "discard-request", id.toString())
            .to(Map.of("state", state.name())));
  }

  private static String words(State state) {
    return switch (state) {
      case APPROVED -> "approve";
      case REJECTED -> "reject";
      default -> "expire";
    };
  }

  public void expire() {
    Instant now = clock.instant();
    rounds.<Boolean>work(
        "expiry of discard requests",
        more ->
            transaction.execute(
                status -> {
                  List<UUID> old =
                      database
                          .sql(
                              """
                              select id from suspense_discard_request
                               where state = 'OPEN' and requested_at <= ?
                               order by id
                               limit ?
                                 for update skip locked
                              """)
                          .params(Timestamp.from(now.minus(OPEN_FOR)), AT_ONCE)
                          .query(UUID.class)
                          .list();
                  old.forEach(id -> end(id, State.EXPIRED, null, now));
                  return old.isEmpty() ? null : Boolean.TRUE;
                }));
  }

  private Request read(UUID id) {
    return database
        .sql("select * from suspense_discard_request where id = ?")
        .param(id)
        .query(Discards::request)
        .single();
  }

  private static Request request(ResultSet row, int number) throws SQLException {
    OffsetDateTime decided = row.getObject("decided_at", OffsetDateTime.class);
    return new Request(
        row.getObject("id", UUID.class),
        row.getString("note"),
        row.getInt("record_count"),
        row.getBigDecimal("units_total"),
        Json.MAPPER.readValue(row.getString("contents"), Contents.class),
        State.valueOf(row.getString("state")),
        row.getString("requested_by"),
        row.getObject("requested_at", OffsetDateTime.class).toInstant(),
        row.getString("decided_by"),
        decided == null ? null : decided.toInstant());
  }
}
