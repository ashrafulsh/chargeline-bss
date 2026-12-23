package dev.chargeline.insight.application;

import dev.chargeline.insight.domain.ChainWalk;
import dev.chargeline.insight.domain.ChainWalk.Finding;
import dev.chargeline.insight.domain.ChainWalk.Head;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.insight.domain.Verification;
import dev.chargeline.insight.domain.Verification.Chain;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;

@Component
public class Verifications {

  public static final JobQueue QUEUE =
      new JobQueue("insight.audit-verify", Duration.ofSeconds(5), Duration.ofMinutes(1), 5);

  private static final int PART = 500;
  private static final int MOST_SERVICES = 100;

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Outbox outbox;
  private final Audit audit;
  private final Clock clock;

  Verifications(
      JdbcClient database,
      TransactionTemplate transaction,
      Outbox outbox,
      Audit audit,
      Clock clock) {
    this.database = database;
    this.transaction = transaction;
    this.outbox = outbox;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional
  public Verification ask() {
    Instant now = clock.instant();
    UUID id = Uuid7.at(now);
    database
        .sql("insert into audit_verification (tenant_id, id, asked_at) values (?, ?, ?)")
        .params(TenantContext.require(), id, Timestamp.from(now))
        .update();
    audit.record(Change.of("audit.verify", "audit", "trail"));
    outbox.enqueue(QUEUE, List.of(new Message(id.toString(), "audit.verify", 1, Map.of("id", id))));
    return new Verification(id, now, null, null);
  }

  @Transactional(readOnly = true)
  public Optional<Verification> read(UUID id) {
    return database
        .sql(
            """
            select id, asked_at, finished_at, chains from audit_verification
             where tenant_id = ? and id = ?
            """)
        .params(TenantContext.require(), id)
        .query(
            (row, number) ->
                new Verification(
                    id,
                    row.getObject("asked_at", OffsetDateTime.class).toInstant(),
                    instant(row.getObject("finished_at", OffsetDateTime.class)),
                    chains(row.getString("chains"))))
        .optional();
  }

  public void run(UUID id) {
    Map<String, Chain> chains = new TreeMap<>();
    strays().forEach(stray -> chains.put(stray.service(), stray));
    heads()
        .forEach(
            head ->
                chains.merge(
                    head.service(),
                    checked(head),
                    (stray, walked) -> walked.fault() == null ? stray : walked));
    transaction.executeWithoutResult(
        status ->
            database
                .sql(
                    """
                    update audit_verification set finished_at = ?, chains = cast(? as jsonb)
                     where tenant_id = ? and id = ? and finished_at is null
                    """)
                .params(
                    Timestamp.from(clock.instant()),
                    Rows.JSON.writeValueAsString(chains.values()),
                    TenantContext.require(),
                    id)
                .update());
  }

  private Chain checked(Head head) {
    return Stream.of(walked(head), foundOnArrival(head.service()))
        .flatMap(Optional::stream)
        .min(Comparator.comparingLong(Finding::seq))
        .map(Chain::broken)
        .orElseGet(() -> Chain.whole(head.service(), head.seq()));
  }

  private Optional<Finding> walked(Head head) {
    ChainWalk walk = ChainWalk.fromTheStart(head.service());
    List<Recorded> part = part(head, 0, new UUID(0, 0));
    while (!part.isEmpty()) {
      Optional<Finding> first = part.stream().map(walk::step).flatMap(Optional::stream).findFirst();
      if (first.isPresent()) {
        return first;
      }
      Recorded last = part.getLast();
      part = part.size() < PART ? List.of() : part(head, last.seq(), last.id());
    }
    return walk.endsAt(head);
  }

  List<Head> heads() {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select service, last_seq as seq, encode(last_hash, 'hex') as hash
                      from audit_archive_chain where tenant_id = ? order by service limit ?
                    """)
                .params(TenantContext.require(), MOST_SERVICES)
                .query(Head.class)
                .list());
  }

  private List<Chain> strays() {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select a.service, coalesce(c.last_seq, 0) as entries, min(a.seq) as broken_at,
                      'STRAY' as fault
                      from audit_archive a left join audit_archive_chain c
                        on c.tenant_id = a.tenant_id and c.service = a.service
                     where a.tenant_id = ? and a.seq not between 1 and coalesce(c.last_seq, 0)
                     group by a.service, c.last_seq order by a.service limit ?
                    """)
                .params(TenantContext.require(), MOST_SERVICES)
                .query(Chain.class)
                .list());
  }

  private List<Recorded> part(Head head, long seq, UUID id) {
    return transaction.execute(
        status ->
            database
                .sql(
                    "select "
                        + Rows.WITH_VALUES
                        + """
                          from audit_archive
                          where tenant_id = ? and service = ? and (seq, id) > (?, ?) and seq <= ?
                          order by seq, id limit ?
                          """)
                .params(TenantContext.require(), head.service(), seq, id, head.seq(), PART)
                .query(Rows::recorded)
                .list());
  }

  private Optional<Finding> foundOnArrival(String service) {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select service, seq, fault from audit_finding
                     where tenant_id = ? and service = ? order by seq, found_at limit 1
                    """)
                .params(TenantContext.require(), service)
                .query(Finding.class)
                .optional());
  }

  private static Instant instant(OffsetDateTime moment) {
    return moment == null ? null : moment.toInstant();
  }

  private static List<Chain> chains(String json) {
    return json == null ? null : Rows.JSON.readValue(json, new TypeReference<>() {});
  }
}
