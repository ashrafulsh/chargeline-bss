package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventBatchIT extends MediationTest {

  @Test
  void everyRecordHasItsAnswer() {
    line(NUMBER);
    var batch =
        batch(
            List.of(
                record("a", NUMBER, "5"),
                record("a", NUMBER, "5"),
                record("a", NUMBER, "6"),
                record("b", "+9995559999", "5"),
                record("c", NUMBER, "-1")));

    Answer first = post(tomas(), "/usage-events", batch);

    assertThat(first.status()).as(first.text()).isEqualTo(200);
    assertThat(results(first))
        .containsExactly(
            "a ACCEPTED -",
            "a DUPLICATE -",
            "a SUSPENDED CONFLICT",
            "b SUSPENDED UNKNOWN_IDENTIFIER",
            "c SUSPENDED BAD_VALUE");
    assertThat(sent("usage.normalized")).hasSize(1);
    assertThat(sent("usage.normalized").getFirst().has("fileId")).isFalse();
    everythingAddsUp();
    assertThat(results(post(tomas(), "/usage-events", batch(List.of(record("a", NUMBER, "5"))))))
        .containsExactly("a DUPLICATE -");
  }

  @Test
  void aBatchThatCannotBeReadChangesNothing() {
    line(NUMBER);
    Map<String, String> usual = record("a", NUMBER, "5");
    refused(batch(List.of()), 422, "batch.size-invalid");
    refused(
        Map.of("source", SOURCE, "records", Collections.nCopies(1001, usual)),
        422,
        "batch.size-invalid");
    refused(batch(List.of(usual, record("b", "\u0000", "5"))), 422, "batch.text-invalid");
    refused(batch(List.of(usual, record("x".repeat(201), NUMBER, "5"))), 422, "batch.text-invalid");
    refused(Map.of("source", "TT-NONE-1", "records", List.of(usual)), 422, "source.unknown");
    refused(Map.of("records", List.of(usual)), 400, "value-missing");
    assertThat(count("select count(*) from usage_record")).isZero();
  }

  @Test
  void aThousandRecordsTakeAsManyRoundTripsAsOne() {
    line(NUMBER);
    int one =
        trips.during(
            () -> post(tomas(), "/usage-events", batch(List.of(record("one", NUMBER, "5")))));
    List<Map<String, String>> many = new ArrayList<>();
    for (int no = 0; no < 1000; no++) {
      many.add(record("many-" + no, no % 10 == 0 ? "+9995559999" : NUMBER, "5"));
    }

    int thousand =
        trips.during(
            () -> post(tomas(), "/usage-events", Map.of("source", SOURCE, "records", many)));

    assertThat(thousand).as(trips.seen().toString()).isLessThanOrEqualTo(one + 1);
    assertThat(thousand).isLessThanOrEqualTo(12);
    assertThat(count("select count(*) from usage_record")).isEqualTo(901);
  }

  private void refused(Object batch, int status, String problem) {
    Answer answer = post(tomas(), "/usage-events", batch);
    assertThat(answer.status()).as(problem).isEqualTo(status);
    assertThat(answer.problem()).isEqualTo(problem);
  }

  private static Map<String, Object> batch(List<Map<String, String>> records) {
    return Map.of("source", SOURCE, "records", records);
  }

  private static Map<String, String> record(String id, String number, String units) {
    Map<String, String> record = new HashMap<>();
    record.put("recordId", id);
    record.put("identifierKind", "MSISDN");
    record.put("identifier", number);
    record.put("ratingGroup", "30");
    record.put("start", UsageFileText.START);
    record.put("seconds", "5");
    record.put("otherUnits", units);
    record.put("chargingId", "ch-1");
    record.put("part", "1");
    record.put("last", "F");
    return record;
  }

  private static List<String> results(Answer answer) {
    return answer
        .body()
        .get("items")
        .valueStream()
        .map(
            item ->
                item.get("recordId").asString()
                    + " "
                    + item.get("result").asString()
                    + " "
                    + item.path("reason").asString("-"))
        .toList();
  }

  @Test
  void aSourceThatOnlySendsBatchesIsNotSilent() {
    line(NUMBER);
    itIs("2027-01-16T12:00:00Z");
    assertThat(get(tomas(), "/sources").body().at("/items/0/silent").asBoolean()).isTrue();

    post(tomas(), "/usage-events", batch(List.of(record("a", NUMBER, "5"))));

    assertThat(get(tomas(), "/sources").body().at("/items/0/silent").asBoolean()).isFalse();
  }
}
