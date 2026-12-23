package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.core.AuditChain;
import dev.chargeline.platform.core.AuditEntry;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.RoundTrips;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Import(RoundTrips.class)
class AuditIT extends MessagingTest {

  private record Kept(AuditEntry entry, String previous, String hash) {}

  private static final Change CHANGE = Change.of("plan.change", "plan", "gold");

  private final UUID tenant = UUID.randomUUID();

  @Autowired private Audit audit;
  @Autowired private TransactionTemplate transaction;
  @Autowired private RoundTrips trips;

  @Test
  void aChangeLeavesOneEntryWithItsFieldsAndItsEvent() {
    Instant before = databaseTime();

    record(
        CHANGE
            .because("the customer asked")
            .from(Map.of("price", new BigDecimal("10.50"), "name", "Gold", "old", 1))
            .to(Map.of("price", new BigDecimal("12.00"), "name", "Gold", "fresh", List.of("a"))));

    Kept kept = entries().getFirst();
    AuditEntry entry = kept.entry();
    assertThat(entries()).hasSize(1);
    assertThat(entry.seq()).isOne();
    assertThat(entry.actorId()).isEqualTo("commerce");
    assertThat(entry.actorKind()).isEqualTo("SERVICE");
    assertThat(entry.role()).isNull();
    assertThat(entry.sourceIp()).isNull();
    assertThat(entry.action()).isEqualTo("plan.change");
    assertThat(entry.subjectType()).isEqualTo("plan");
    assertThat(entry.subjectId()).isEqualTo("gold");
    assertThat(entry.reason()).isEqualTo("the customer asked");
    assertThat(entry.before()).hasToString("{old=1, price=10.50}");
    assertThat(entry.after()).hasToString("{fresh=[a], price=12.00}");
    assertThat(entry.at()).isBetween(before, databaseTime());
    assertThat(kept.previous()).isEqualTo("0".repeat(64));

    JsonNode event = event(1);
    assertThat(event.path("service").asString()).isEqualTo("commerce");
    assertThat(event.path("prevHash").asString()).isEqualTo(kept.previous());
    assertThat(event.path("hash").asString()).isEqualTo(kept.hash());
    assertThat(event.path("id").asString()).isEqualTo(entry.id().toString());
    assertThat(event.path("after").path("price").decimalValue()).isEqualByComparingTo("12");
  }

  @Test
  void theHashesCanBeWorkedOutAgainFromTheTable() {
    record(CHANGE.to(Map.of("text", "\u00e9 \"\\\n\u0001 \ud83d\ude00", "share", 0.1)));
    record(CHANGE.to(Map.of("deep", Map.of("b", 1L, "a", List.of(true, "x")))));
    in(() -> audit.record(IntStream.range(0, 3).mapToObj(n -> CHANGE.because("n" + n)).toList()));

    byte[] previous = AuditChain.start();
    for (Kept kept : entries()) {
      assertThat(kept.previous()).isEqualTo(HexFormat.of().formatHex(previous));
      previous = AuditChain.next(previous, kept.entry());
      assertThat(kept.hash()).isEqualTo(HexFormat.of().formatHex(previous));
    }
    assertThat(entries())
        .extracting(kept -> kept.entry().seq())
        .containsExactly(1L, 2L, 3L, 4L, 5L);
  }

  @Test
  void aSecretShowsOnlyWhetherItIsTheSame() {
    Map<String, Object> first = Map.of("msisdn", new Change.Secret("+999 555 0100"));
    Map<String, Object> second = Map.of("msisdn", new Change.Secret("+999 555 0101"));
    record(CHANGE.from(first).to(second));
    record(CHANGE.from(second).to(first));
    record(CHANGE.from(first).to(first));
    record(CHANGE.to(Map.of("holder", Map.of("phone", new Change.Secret("+999 555 0100")))));

    List<AuditEntry> all = entries().stream().map(Kept::entry).toList();
    assertThat((String) all.get(0).before().get("msisdn")).matches("\\*\\*\\* [0-9a-f]{16}");
    assertThat(all.get(0).before()).isEqualTo(all.get(1).after()).isNotEqualTo(all.get(0).after());
    assertThat(all.get(2).before()).isNull();
    assertThat(all.get(2).after()).isNull();
    assertThat(all.get(3).after()).hasToString("{holder={phone=***}}");
    assertThat(LongStream.rangeClosed(1, 4).mapToObj(seq -> event(seq).toString()).toList())
        .noneMatch(text -> text.contains("+999") || text.contains("555 010"));
  }

  @Test
  void aVeryLargeValueIsCutWithItsSizeAndHash() {
    record(CHANGE.to(Map.of("note", "\"\u00e9".repeat(350_000))));

    AuditEntry entry = entries().getFirst().entry();
    assertThat(entry.after()).containsOnlyKeys("cut", "bytes", "sha256");
    assertThat((String) entry.after().get("cut")).startsWith("{\"note\":\"\\\"\u00e9");
    assertThat(entry.after().get("bytes")).hasToString("1400011");
    assertThat((String) entry.after().get("sha256")).matches("[0-9a-f]{64}");
    assertThat(
            Envelope.JSON.writeValueAsString(entry.after()).getBytes(StandardCharsets.UTF_8).length)
        .isBetween(16 * 1024, 32 * 1024);
  }

  @Test
  void theEntryAndTheChangeStandOrFallTogether() {
    AtomicReference<String> written = new AtomicReference<>();

    assertThatThrownBy(
            () ->
                in(
                    () -> {
                      audit.record(CHANGE);
                      throw new IllegalStateException("the change failed");
                    }))
        .hasMessage("the change failed");
    assertThat(entries()).isEmpty();

    assertThatThrownBy(
            () ->
                in(
                    () -> {
                      database
                          .sql(
                              "insert into probe_effect"
                                  + " (tenant_id, consumer, message_id, event_key, number)"
                                  + " values (?, 'audit', ?, 'audit', 1)")
                          .params(tenant, UUID.randomUUID())
                          .update();
                      written.set("yes");
                      audit.record(CHANGE.because("x".repeat(501)));
                    }))
        .isInstanceOf(DataAccessException.class);
    assertThat(written.get()).isEqualTo("yes");
    assertThat(count("select count(*) from probe_effect where consumer = 'audit'")).isZero();
    assertThat(entries()).isEmpty();
  }

  @Test
  void anEntryNeedsTheTransactionOfItsChange() {
    assertThatThrownBy(() -> TenantContext.call(tenant, () -> recorded(CHANGE)))
        .hasMessageContaining("transaction");
    assertThatThrownBy(() -> in(() -> audit.recordAlone(CHANGE)))
        .hasMessageContaining("transaction");

    TenantContext.call(
        tenant,
        () -> {
          audit.recordAlone(CHANGE);
          return null;
        });
    assertThat(entries()).hasSize(1);
  }

  @Test
  void theServiceCannotChangeOrDeleteWhatItWrote() {
    record(CHANGE);

    for (String attempt :
        List.of(
            "update audit_entry set reason = 'other'",
            "delete from audit_entry",
            "truncate audit_entry",
            "delete from audit_chain")) {
      assertThatThrownBy(() -> in(() -> database.sql(attempt).update()))
          .as(attempt)
          .isInstanceOf(DataAccessException.class)
          .hasMessageContaining("permission denied");
    }
  }

  @Test
  void manyEntriesCostAsMuchAsOne() {
    int one = trips.during(() -> record(CHANGE));
    int hundred =
        trips.during(
            () ->
                in(
                    () ->
                        audit.record(
                            IntStream.range(0, 100)
                                .mapToObj(n -> CHANGE.because("n" + n))
                                .toList())));

    assertThat(one).as(() -> trips.seen().toString()).isEqualTo(3);
    assertThat(hundred).isEqualTo(3);
  }

  private void record(Change change) {
    in(() -> audit.record(change));
  }

  private Void recorded(Change change) {
    audit.record(change);
    return null;
  }

  private void in(Runnable work) {
    TenantContext.call(
        tenant,
        () -> {
          transaction.executeWithoutResult(status -> work.run());
          return null;
        });
  }

  private Instant databaseTime() {
    return database
        .sql("select clock_timestamp()")
        .query(OffsetDateTime.class)
        .single()
        .toInstant();
  }

  private long count(String sql) {
    return TenantContext.call(
        tenant, () -> transaction.execute(status -> database.sql(sql).query(Long.class).single()));
  }

  private JsonNode event(long seq) {
    return TenantContext.call(
        tenant,
        () ->
            transaction.execute(
                status ->
                    database
                        .sql(
                            "select payload from outbox_event where tenant_id = ?"
                                + " and target = 'platform.audit.v1'"
                                + " and type = 'audit.recorded'"
                                + " and event_key = ? and (payload ->> 'seq')::bigint = ?")
                        .params(tenant, tenant.toString(), seq)
                        .query((row, n) -> Envelope.JSON.readTree(row.getString(1)))
                        .single()));
  }

  private List<Kept> entries() {
    return TenantContext.call(
        tenant,
        () ->
            transaction.execute(
                status ->
                    database
                        .sql("select *, host(source_ip) as ip from audit_entry order by seq")
                        .query(AuditIT::kept)
                        .list()));
  }

  private static Kept kept(ResultSet row, int number) throws SQLException {
    HexFormat hex = HexFormat.of();
    return new Kept(
        new AuditEntry(
            row.getObject("tenant_id", UUID.class),
            row.getLong("seq"),
            row.getObject("id", UUID.class),
            row.getString("actor_id"),
            row.getString("actor_kind"),
            row.getString("role"),
            row.getString("action"),
            row.getString("subject_type"),
            row.getString("subject_id"),
            row.getString("reason"),
            row.getString("ip"),
            row.getString("trace_id"),
            values(row.getString("before")),
            values(row.getString("after")),
            row.getObject("at", OffsetDateTime.class).toInstant()),
        hex.formatHex(row.getBytes("prev_hash")),
        hex.formatHex(row.getBytes("hash")));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> values(String json) {
    return json == null ? null : Envelope.JSON.readValue(json, LinkedHashMap.class);
  }
}
