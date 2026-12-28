package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.mediation.application.Suspense;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SuspenseIT extends MediationTest {

  private static final String STRANGE = "+9995559999";
  private static final int MOST_AT_ONCE = 10_000;

  @Autowired private Suspense suspense;

  @Test
  void aRepairedIdentifierMakesTheRecordCount() {
    UUID line = line(NUMBER);
    UUID file =
        loaded(new UsageFileText(SOURCE, 1).with("a", STRANGE, 5).with("b", NUMBER, 7)).id();
    UUID record = suspended("a");

    Answer done = repair(record, Map.of("identifierKind", "MSISDN", "identifier", NUMBER));

    assertThat(done.text()).isEqualTo("{\"accepted\":1,\"duplicate\":0,\"suspended\":0}");
    assertThat(counts(read(file))).containsExactly(2L, 2L, 0L, 0L, 0L);
    assertThat(sent("usage.normalized"))
        .hasSize(2)
        .allSatisfy(
            usage -> assertThat(usage.get("subscriptionId").asString()).isEqualTo(line.toString()));
    assertThat(audit("suspense.reprocess")).containsExactly(record + " true");
    everythingAddsUp();
    assertThat(repair(record, Map.of("ratingGroup", "10")).problem())
        .isEqualTo("suspense.nothing-open");
  }

  @Test
  void theOriginalAfterARepairIsADuplicate() {
    line(NUMBER);
    loaded(new UsageFileText(SOURCE, 1).with("a", STRANGE, 5));
    repair(suspended("a"), Map.of("identifierKind", "MSISDN", "identifier", NUMBER));

    var again = loaded(new UsageFileText(SOURCE, 2).with("a", STRANGE, 5));

    assertThat(counts(again)).containsExactly(1L, 0L, 1L, 0L, 0L);
  }

  @Test
  void twoWaitingCopiesBecomeOneRecordAndOneDuplicate() {
    loaded(new UsageFileText(SOURCE, 1).with("a", NUMBER, 5));
    loaded(new UsageFileText(SOURCE, 2).with("a", NUMBER, 5));
    line(NUMBER);

    Answer done = post(tomas(), "/suspense/reprocess", Map.of("reason", "UNKNOWN_IDENTIFIER"));

    assertThat(done.text()).isEqualTo("{\"accepted\":1,\"duplicate\":1,\"suspended\":0}");
    everythingAddsUp();
  }

  @Test
  void aRatingGroupIsRepairedAndAConflictStays() {
    line(NUMBER);
    loaded(
        new UsageFileText(SOURCE, 1)
            .with("a", "MSISDN", NUMBER, "77", UsageFileText.START, "1", "5", "1", "F")
            .with("b", NUMBER, 5)
            .with("b", NUMBER, 6));

    assertThat(repair(suspended("a"), Map.of("ratingGroup", "20")).body().get("accepted").asInt())
        .isEqualTo(1);
    assertThat(repair(suspended("b"), Map.of("ratingGroup", "20")).body().get("suspended").asInt())
        .isEqualTo(1);
    assertThat(get(tomas(), "/suspense/summary").body().at("/items/0/reason").asString())
        .isEqualTo("CONFLICT");
    everythingAddsUp();
  }

  @Test
  void aLateActivationIsNoticedWithinTheHour() {
    loaded(new UsageFileText(SOURCE, 1).with("a", NUMBER, 5));
    line(NUMBER);
    suspense.retry();
    assertThat(count("select count(*) from usage_record")).isZero();

    itIs("2027-01-16T10:30:00Z");
    suspense.retry();

    assertThat(count("select count(*) from usage_record")).isEqualTo(1);
    assertThat(sent("usage.normalized")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void theServiceStopsTryingAfterFortyEightHours() {
    loaded(new UsageFileText(SOURCE, 1).with("a", NUMBER, 5));
    Instant start = Instant.parse(NOW);
    for (int hour = 1; hour <= 50; hour++) {
      itIs(start.plus(Duration.ofHours(hour)).toString());
      suspense.retry();
    }

    Answer list = get(tomas(), "/suspense");

    assertThat(list.body().at("/items/0/attempts").asInt()).isEqualTo(48);
    assertThat(list.body().at("/items/0").has("nextTryAt")).isFalse();
    assertThat(list.body().at("/items/0/state").asString()).isEqualTo("OPEN");
  }

  @Test
  void theListHidesTheLineAndReadingItLeavesAnEntry() {
    loaded(new UsageFileText(SOURCE, 1).with("a", STRANGE, 5));
    UUID record = suspended("a");

    assertThat(get(tomas(), "/suspense").text())
        .contains(record.toString())
        .doesNotContain(STRANGE);
    assertThat(audit("suspense.read")).isEmpty();
    Answer detail = get(tomas(), "/suspense/records/" + record);

    assertThat(detail.body().at("/raw/identifier").asString()).isEqualTo(STRANGE);
    assertThat(audit("suspense.read")).hasSize(1);
    assertThat(get(tomas(), "/suspense/records/" + UUID.randomUUID()).status()).isEqualTo(404);
  }

  @Test
  void theTableForASpreadsheetHasNoFormulasAndNoLines() {
    loaded(
        new UsageFileText(SOURCE, 1)
            .with(
                "=cmd|' /C calc'!A0".replace('|', '/'),
                "MSISDN",
                STRANGE,
                "10",
                "+1",
                "1",
                "5",
                "1",
                "F"));

    Answer table = get(tomas(), "/suspense/export?reason=BAD_VALUE");

    assertThat(table.status()).isEqualTo(200);
    assertThat(table.text())
        .startsWith("\uFEFF\"Record\",\"Source\"")
        .contains("\"'=cmd/' /C calc'!A0\"")
        .contains("\"'+1\"")
        .doesNotContain(STRANGE);
    assertThat(audit("suspense.export")).hasSize(1);
  }

  @Test
  void aChoiceIsEitherRecordsOrAReason() {
    UUID some = UUID.randomUUID();
    Map<String, Object> both = new HashMap<>();
    both.put("ids", List.of(some));
    both.put("reason", "CONFLICT");
    assertThat(post(tomas(), "/suspense/reprocess", both).problem()).isEqualTo("choice-invalid");
    assertThat(post(tomas(), "/suspense/reprocess", Map.of()).problem())
        .isEqualTo("choice-invalid");
    assertThat(
            post(
                    tomas(),
                    "/suspense/reprocess",
                    Map.of("reason", "CONFLICT", "fix", Map.of("ratingGroup", "10")))
                .problem())
        .isEqualTo("fix-invalid");
    assertThat(repair(some, Map.of("identifier", NUMBER)).problem()).isEqualTo("fix-invalid");
    assertThat(repair(some, Map.of("ratingGroup", "1a")).problem()).isEqualTo("fix-invalid");
    assertThat(repair(some, Map.of("ratingGroup", "10")).problem())
        .isEqualTo("suspense.nothing-open");
  }

  @Test
  void anotherOperatorSeesNothing() {
    loaded(new UsageFileText(SOURCE, 1).with("a", STRANGE, 5));
    UUID record = suspended("a");
    aNewOperatorWithOneSource();

    assertThat(get(tomas(), "/suspense/records/" + record).status()).isEqualTo(404);
    assertThat(repair(record, Map.of("ratingGroup", "10")).problem())
        .isEqualTo("suspense.nothing-open");
    assertThat(get(tomas(), "/suspense").body().get("items")).isEmpty();
  }

  private Answer repair(UUID record, Map<String, Object> fix) {
    return post(tomas(), "/suspense/reprocess", Map.of("ids", List.of(record), "fix", fix));
  }

  private List<String> audit(String action) {
    return owner()
        .queryForList(
            """
            select subject_id || ' ' || (after::text not like '%+999%') from audit_entry
             where tenant_id = ? and action = ? order by seq
            """,
            String.class, operator, action);
  }

  @Test
  void twoInstancesTryADueRecordOnce() throws Exception {
    loaded(new UsageFileText(SOURCE, 1).with("a", STRANGE, 5));
    itIs("2027-01-16T10:30:00Z");
    try (var threads = Executors.newFixedThreadPool(2);
        Connection holder = owner().getDataSource().getConnection();
        var lock =
            holder.prepareStatement(
                "select id from usage_source where tenant_id = ? for update")) {
      holder.setAutoCommit(false);
      lock.setObject(1, operator);
      lock.executeQuery();
      var both = List.of(threads.submit(suspense::retry), threads.submit(suspense::retry));
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(20))
          .until(
              () ->
                  owner()
                          .queryForObject(
                              """
                              select count(*) from pg_stat_activity
                               where datname = 'mediation' and wait_event_type = 'Lock'
                              """,
                              Integer.class)
                      == 2);
      holder.rollback();
      for (var one : both) {
        one.get();
      }
    }

    assertThat(get(tomas(), "/suspense").body().at("/items/0/attempts").asInt()).isEqualTo(1);
  }

  @Test
  void recordsPastTheLimitGetTheirTurn() {
    UsageFileText many = new UsageFileText(SOURCE, 1);
    for (int no = 0; no < MOST_AT_ONCE + 5; no++) {
      many.with("rec-" + no, STRANGE, 5);
    }
    loaded(many);

    for (int round = 0; round < 2; round++) {
      assertThat(
              post(tomas(), "/suspense/reprocess", Map.of("reason", "UNKNOWN_IDENTIFIER"))
                  .body()
                  .get("suspended")
                  .asInt())
          .isEqualTo(MOST_AT_ONCE);
    }

    assertThat(count("select min(attempts) from suspense_record")).isEqualTo(1);
    everythingAddsUp();
  }
}
