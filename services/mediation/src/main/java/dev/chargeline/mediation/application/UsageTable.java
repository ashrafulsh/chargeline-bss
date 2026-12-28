package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Entry.Source;
import dev.chargeline.mediation.application.Intake.Known;
import dev.chargeline.mediation.application.Intake.Outcome;
import dev.chargeline.mediation.application.Intake.Result;
import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.mediation.domain.UsageFact;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class UsageTable {

  private static final Duration RETRY_AFTER = Duration.ofHours(1);
  private static final int MOST_RETRIES = 48;

  private record Asked(
      int no, UUID sourceId, String kind, String value, Instant at, String recordId, int part) {}

  private record Row(
      LocalDate day,
      String key,
      String content,
      UUID sourceId,
      UUID fileId,
      String recordId,
      int part,
      boolean isFinal,
      UUID subscriptionId,
      UUID accountId,
      int ratingGroup,
      Instant start,
      Instant end,
      long units,
      Long uplink,
      Long downlink,
      String chargingId,
      String network,
      Instant receivedAt) {}

  private record Suspended(
      UUID id,
      UUID sourceId,
      UUID fileId,
      Suspicion reason,
      Object raw,
      Object fix,
      BigInteger units,
      LocalDate countedDay,
      Instant receivedAt,
      Instant nextTryAt) {}

  private record Tried(
      UUID id, String state, Suspicion reason, Object fix, LocalDate countedDay, boolean retries) {}

  private static final String INSERT_RECORDS =
      """
      insert into usage_record (tenant_id, event_day, dedupe_key, content_hash, source_id, file_id,
        record_ref, part_no, is_final, subscription_id, billing_account_id, rating_group, start_at,
        end_at, units, uplink, downlink, charging_id, serving_network, received_at)
      select :tenant, day, decode(key, 'hex'), decode(content, 'hex'), "sourceId", "fileId",
        "recordId", part, "isFinal", "subscriptionId", "accountId", "ratingGroup", start, "end",
        units, uplink, downlink, "chargingId", network, "receivedAt"
      from jsonb_to_recordset(cast(:rows as jsonb)) as row (
        day date, key text, content text, "sourceId" uuid, "fileId" uuid, "recordId" text, part int,
        "isFinal" boolean, "subscriptionId" uuid, "accountId" uuid, "ratingGroup" int,
        start timestamptz, "end" timestamptz, units bigint, uplink bigint, downlink bigint,
        "chargingId" text, network text, "receivedAt" timestamptz)
      """;

  private static final String INSERT_SUSPENDED =
      """
      insert into suspense_record (id, tenant_id, source_id, file_id, reason, raw, fix, units,
        counted_day, received_at, next_try_at)
      select id, :tenant, "sourceId", "fileId", reason, raw, fix, units, "countedDay",
        "receivedAt", "nextTryAt"
      from jsonb_to_recordset(cast(:rows as jsonb)) as row (
        id uuid, "sourceId" uuid, "fileId" uuid, reason text, raw jsonb, fix jsonb, units numeric,
        "countedDay" date, "receivedAt" timestamptz, "nextTryAt" timestamptz)
      """;

  private static final String UPDATE_SUSPENDED =
      """
      update suspense_record s
         set state = t.state, reason = coalesce(t.reason, s.reason), fix = t.fix,
             counted_day = t."countedDay", attempts = s.attempts + 1,
             next_try_at = case
               when t.retries and s.attempts + 1 < :mostRetries
                 then cast(:nextTry as timestamptz) end
        from jsonb_to_recordset(cast(:rows as jsonb)) as t (
          id uuid, state text, reason text, fix jsonb, "countedDay" date, retries boolean)
       where s.id = t.id
      """;

  private final JdbcClient database;

  UsageTable(JdbcClient database) {
    this.database = database;
  }

  Optional<Source> lockedSource(String code) {
    return database
        .sql(
            """
            select id, code, overlaps_live from usage_source
             where code = ? and state = 'ACTIVE' for no key update
            """)
        .param(code)
        .query(Source.class)
        .optional();
  }

  void isHeard(UUID source, Instant now) {
    database
        .sql("update usage_source set last_file_at = ? where id = ?")
        .params(Timestamp.from(now), source)
        .update();
  }

  List<Known> known(List<Entry> entries, List<UsageFact> facts) {
    List<Asked> asked =
        IntStream.range(0, entries.size())
            .mapToObj(
                no -> {
                  UsageFact fact = facts.get(no);
                  UUID source = entries.get(no).source().id();
                  return fact == null
                      ? new Asked(no, source, null, null, null, null, 0)
                      : new Asked(
                          no,
                          source,
                          fact.identifierKind(),
                          fact.identifier(),
                          fact.start(),
                          fact.recordId(),
                          fact.part());
                })
            .toList();
    return database
        .sql(
            """
            select asked.no,
                   owner.subscription_id is not null or exists (
                     select from identifier_map m where m.kind = asked.kind and m.value = asked.value)
                     as is_known,
                   owner.subscription_id, owner.billing_account_id as account_id,
                   encode(before.content_hash, 'hex') as content_hash
              from jsonb_to_recordset(cast(:asked as jsonb)) as asked (
                no int, "sourceId" uuid, kind text, value text, at timestamptz, "recordId" text, part int)
              left join lateral (
                select m.subscription_id, m.billing_account_id
                  from identifier_map m
                 where m.kind = asked.kind and m.value = asked.value and m.valid_from <= asked.at
                   and (m.valid_to is null or asked.at < m.valid_to)
                 limit 1) owner on true
              left join lateral (
                select r.content_hash
                  from usage_record r
                 where r.source_id = asked."sourceId" and r.record_ref = asked."recordId"
                   and r.part_no = asked.part
                 limit 1) before on true
             order by asked.no
             limit :most
            """)
        .param("asked", Json.text(asked))
        .param("most", asked.size())
        .query(Known.class)
        .list();
  }

  void insertRecords(List<Outcome> accepted) {
    database
        .sql(INSERT_RECORDS)
        .param("tenant", TenantContext.require())
        .param("rows", Json.text(accepted.stream().map(UsageTable::row).toList()))
        .update();
  }

  private static Row row(Outcome outcome) {
    Entry entry = outcome.entry();
    UsageFact fact = outcome.fact();
    return new Row(
        fact.day(),
        outcome.marks().key(),
        outcome.marks().content(),
        entry.source().id(),
        entry.fileId(),
        fact.recordId(),
        fact.part(),
        fact.isFinal(),
        outcome.owner().subscriptionId(),
        outcome.owner().accountId(),
        fact.ratingGroup(),
        fact.start(),
        fact.end(),
        fact.units(),
        fact.uplink(),
        fact.downlink(),
        fact.chargingId(),
        fact.network(),
        entry.receivedAt());
  }

  void keepInSuspense(List<Outcome> outcomes, Instant now) {
    Instant nextTry = now.plus(RETRY_AFTER);
    List<Suspended> added = new ArrayList<>();
    List<Tried> tried = new ArrayList<>();
    for (Outcome outcome : outcomes) {
      Entry entry = outcome.entry();
      boolean retries = outcome.reason() == Suspicion.UNKNOWN_IDENTIFIER;
      if (entry.suspenseId() != null) {
        boolean stays = outcome.result() == Result.SUSPENDED;
        tried.add(
            new Tried(
                entry.suspenseId(),
                stays ? "OPEN" : "REPROCESSED",
                outcome.reason(),
                entry.fix(),
                stays ? entry.countedDay() : Intake.countedDay(outcome),
                retries));
      } else if (outcome.result() == Result.SUSPENDED) {
        added.add(
            new Suspended(
                Uuid7.at(now),
                entry.source().id(),
                entry.fileId(),
                outcome.reason(),
                entry.raw(),
                entry.fix(),
                entry.raw().positiveUnits(),
                Intake.countedDay(outcome),
                entry.receivedAt(),
                retries ? nextTry : null));
      }
    }
    if (!added.isEmpty()) {
      database
          .sql(INSERT_SUSPENDED)
          .param("tenant", TenantContext.require())
          .param("rows", Json.text(added))
          .update();
    }
    if (!tried.isEmpty()) {
      database
          .sql(UPDATE_SUSPENDED)
          .param("rows", Json.text(tried))
          .param("mostRetries", MOST_RETRIES)
          .param("nextTry", nextTry.toString())
          .update();
    }
  }

  void addCounts(Counts counts) {
    database
        .sql("select add_counts(cast(? as jsonb), cast(? as jsonb))::text")
        .params(Json.text(counts.files()), Json.text(counts.days()))
        .query()
        .singleRow();
  }
}
