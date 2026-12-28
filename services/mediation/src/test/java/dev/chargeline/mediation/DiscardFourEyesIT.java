package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.mediation.application.Discards;
import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class DiscardFourEyesIT extends MediationTest {

  private static final String REQUESTS = "/suspense/discard-requests";

  @Autowired private Discards discards;

  private UUID file;

  @BeforeEach
  void threeRecordsWait() {
    file =
        loaded(
                new UsageFileText(SOURCE, 1)
                    .with("a", "+9995559991", 1)
                    .with("b", "+9995559992", 2)
                    .with("c", "+9995559993", 4))
            .id();
  }

  @Test
  void nobodyDecidesAboutTheirOwnRequest() {
    String both =
        LocalServices.identity()
            .token(
                Map.of(
                    "tenant_id",
                    operator.toString(),
                    "roles",
                    List.of("billing-operator", "finance-controller"),
                    "preferred_username",
                    "sam.both"));
    UUID request =
        post(both, REQUESTS, Map.of("reason", "UNKNOWN_IDENTIFIER", "note", "Test sims")).id();

    for (String way : List.of("approve", "reject")) {
      Answer own = post(both, REQUESTS + "/" + request + "/" + way, null);
      assertThat(own.status()).as(way).isEqualTo(409);
      assertThat(own.problem()).isEqualTo("four-eyes");
    }
    assertThatThrownBy(
            () ->
                owner()
                    .update(
                        """
                        update suspense_discard_request
                           set state = 'APPROVED', decided_by = requested_by, decided_at = now()
                         where id = ?
                        """,
                        request))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("discard_four_eyes");
    assertThat(states()).containsExactly("DISCARD_ASKED", "DISCARD_ASKED", "DISCARD_ASKED");
  }

  @Test
  void anotherPersonGivesTheRecordsUp() {
    Answer asked =
        post(
            tomas(),
            REQUESTS,
            Map.of("ids", List.of(suspended("a"), suspended("b")), "note", "Test sims"));
    assertThat(asked.status()).isEqualTo(201);
    assertThat(asked.body().get("records").asInt()).isEqualTo(2);
    assertThat(asked.text("units")).isEqualTo("3");
    assertThat(asked.text("firstDay")).isEqualTo("2027-01-16");
    assertThat(asked.body().get("sources").toString())
        .isEqualTo("[{\"name\":\"TT-PGW-01\",\"records\":2}]");
    assertThat(asked.text()).doesNotContain("+999");

    Answer again = post(tomas(), REQUESTS, Map.of("ids", List.of(suspended("a")), "note", "Again"));
    assertThat(again.status()).isEqualTo(409);
    Answer repair = post(tomas(), "/suspense/reprocess", Map.of("ids", List.of(suspended("a"))));
    assertThat(repair.status()).isEqualTo(409);
    assertThat(repair.problem()).isEqualTo("suspense.nothing-open");

    Answer list = get(greta(), REQUESTS + "?state=OPEN");
    assertThat(list.body().at("/items/0/id").asString()).isEqualTo(asked.text("id"));
    Answer approved = post(greta(), REQUESTS + "/" + asked.text("id") + "/approve", null);
    assertThat(approved.status()).isEqualTo(200);
    assertThat(approved.text("state")).isEqualTo("APPROVED");
    assertThat(approved.text("decidedBy")).isEqualTo("greta.finance");

    assertThat(states()).containsExactly("DISCARDED", "DISCARDED", "OPEN");
    assertThat(counts(read(file))).containsExactly(3L, 0L, 0L, 3L, 0L);
    everythingAddsUp();
    assertThat(post(greta(), REQUESTS + "/" + asked.text("id") + "/reject", null).problem())
        .isEqualTo("discard-request.decided");
  }

  @Test
  void aRefusalOpensTheRecordsAgain() {
    UUID request = askForAll();

    post(greta(), REQUESTS + "/" + request + "/reject", null);

    assertThat(states()).containsExactly("OPEN", "OPEN", "OPEN");
    line("+9995559991");
    assertThat(
            post(tomas(), "/suspense/reprocess", Map.of("ids", List.of(suspended("a"))))
                .body()
                .get("accepted")
                .asInt())
        .isEqualTo(1);
    everythingAddsUp();
  }

  @Test
  void aRequestWithoutAnAnswerEndsAfterSevenDays() {
    UUID request = askForAll();
    itIs("2027-01-23T09:29:59Z");
    discards.expire();
    assertThat(states()).containsOnly("DISCARD_ASKED");

    itIs("2027-01-23T09:30:00Z");
    Answer late = post(greta(), REQUESTS + "/" + request + "/approve", null);
    discards.expire();

    assertThat(late.problem()).isEqualTo("discard-request.decided");
    assertThat(states()).containsExactly("OPEN", "OPEN", "OPEN");
    assertThat(get(greta(), REQUESTS + "?state=EXPIRED").body().get("items")).hasSize(1);
  }

  @Test
  void eachRoleSeesOnlyItsPart() {
    assertThat(get(greta(), "/suspense").status()).isEqualTo(403);
    assertThat(get(greta(), "/files").status()).isEqualTo(403);
    assertThat(get(tomas(), REQUESTS).status()).isEqualTo(403);
    UUID request = askForAll();
    assertThat(post(tomas(), REQUESTS + "/" + request + "/approve", null).status()).isEqualTo(403);
  }

  private UUID askForAll() {
    return post(tomas(), REQUESTS, Map.of("reason", "UNKNOWN_IDENTIFIER", "note", "Test sims"))
        .id();
  }

  private List<String> states() {
    return owner()
        .queryForList(
            """
            select state from suspense_record where tenant_id = ? order by raw ->> 'recordId'
            """,
            String.class,
            operator);
  }

  @Test
  void aNegativeAmountHidesNothingFromTheApprover() {
    loaded(
        new UsageFileText(SOURCE, 2)
            .with("large", "MSISDN", "+9995559994", "10", UsageFileText.START, "1", "900", "1", "F")
            .with("less", "MSISDN", NUMBER, "10", UsageFileText.START, "1", "-900", "1", "F"));

    Answer asked =
        post(
            tomas(),
            REQUESTS,
            Map.of("ids", List.of(suspended("large"), suspended("less")), "note", "Test sims"));

    assertThat(asked.text("units")).isEqualTo("900");
  }

  @Test
  void theServiceCannotGiveARecordUpWithoutAnApprovedRequest() {
    UUID request = askForAll();
    String gone = "update suspense_record set state = 'DISCARDED', decided_by = 'greta.finance'";

    assertThatThrownBy(() -> asTheService(gone))
        .hasMessageContaining("an approved request is missing");
    post(greta(), REQUESTS + "/" + request + "/reject", null);
    assertThatThrownBy(() -> asTheService(gone + ", discard_request_id = '" + request + "'"))
        .hasMessageContaining("an approved request is missing");
    for (String change :
        List.of(
            "update suspense_record set raw = '{}'",
            "update suspense_record set units = 0",
            "update suspense_discard_request set record_count = 1",
            "update suspense_discard_request set requested_by = 'nobody'",
            "delete from suspense_record")) {
      assertThatThrownBy(() -> asTheService(change))
          .as(change)
          .hasStackTraceContaining("permission denied");
    }
  }

  private void asTheService(String change) {
    inside(() -> database.sql(change).update());
  }
}
