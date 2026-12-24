package dev.chargeline.insight;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.test.LocalServices;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

class AuditSearchIT extends InsightTest {

  private static final String AUDIT = "/api/insight/v1/audit";

  @Test
  void theNewestComeFirstAndAPageGoesOnAfterTheLast() {
    keep(operator, Chains.of(operator, "commerce", 5));

    JsonNode first = json(AUDIT + "?limit=2");
    JsonNode second = json(AUDIT + "?limit=2&after=" + first.path("next").asString());
    JsonNode third = json(AUDIT + "?limit=2&after=" + second.path("next").asString());

    assertThat(subjects(first)).containsExactly("nadia.5", "nadia.4");
    assertThat(subjects(second)).containsExactly("nadia.3", "nadia.2");
    assertThat(subjects(third)).containsExactly("nadia.1");
    assertThat(third.has("next")).isFalse();
    assertThat(first.path("items").path(0).propertyNames())
        .containsExactlyInAnyOrder(
            "id",
            "service",
            "seq",
            "at",
            "actorId",
            "actorKind",
            "role",
            "action",
            "subjectType",
            "subjectId",
            "reason");
  }

  @Test
  void eachFilterNarrowsAndTheyWorkTogether() {
    keep(operator, Chains.of(operator, "commerce", 3));
    insert("cap.lift", "sam.agent", "line", "nadia.2", "2026-12-24T10:00:00Z");

    assertThat(subjects(json(AUDIT + "?subjectId=nadia.2"))).hasSize(2);
    assertThat(subjects(json(AUDIT + "?subjectId=nadia.2&subjectType=line"))).hasSize(1);
    assertThat(subjects(json(AUDIT + "?actor=admin.larkfield"))).hasSize(3);
    assertThat(subjects(json(AUDIT + "?action=cap.lift&actor=sam.agent"))).hasSize(1);
    assertThat(subjects(json(AUDIT + "?action=cap.lift&actor=admin.larkfield"))).isEmpty();
  }

  @Test
  void aDayIsTheDayOfTheOperator() {
    insert("a", "x", "t", "before midnight", "2026-12-09T22:59:59.999999Z");
    insert("a", "x", "t", "at midnight", "2026-12-09T23:00:00Z");
    insert("a", "x", "t", "last moment", "2026-12-10T22:59:59.999999Z");
    insert("a", "x", "t", "next day", "2026-12-10T23:00:00Z");

    assertThat(subjects(json(AUDIT + "?from=2026-12-10&to=2026-12-10")))
        .containsExactly("last moment", "at midnight");
    assertThat(subjects(json(AUDIT + "?to=2026-12-09"))).containsExactly("before midnight");
  }

  @Test
  void theEntryShowsWhatChanged() {
    Recorded entry = Chains.of(operator, "commerce", 1).getFirst();
    keep(operator, List.of(entry));

    JsonNode detail = json(AUDIT + "/entries/" + entry.id());

    assertThat(detail.path("before").path("lastName").asString()).isEqualTo("Brook");
    assertThat(detail.path("after").path("price").decimalValue()).isEqualByComparingTo("0.000001");
    assertThat(detail.path("sourceIp").asString()).isEqualTo("203.0.113.7");
    assertThat(detail.path("hash").asString()).isEqualTo(entry.hash());
    assertThat(detail.path("traceId").asString()).isEqualTo(entry.traceId());
    assertThat(detail.path("traceAddress").asString())
        .isEqualTo("http://tracing.test/find?id=" + entry.traceId());
    assertThat(detail.path("entry").path("reason").asString()).isEqualTo("asked for");
  }

  @Test
  void anotherOperatorFindsNothing() {
    Recorded entry = Chains.of(operator, "commerce", 1).getFirst();
    keep(operator, List.of(entry));
    UUID other = newOperator("UTC");

    assertThat(subjects(body(as(other), AUDIT))).isEmpty();
    as(other).get().uri(AUDIT + "/entries/" + entry.id()).exchange().expectStatus().isNotFound();
  }

  @Test
  void lookingIntoTheTrailLeavesAnEntry() {
    Recorded entry = Chains.of(operator, "commerce", 30).getFirst();
    keep(operator, Chains.of(operator, "commerce", 30));

    JsonNode page = json(AUDIT + "?actor=admin.larkfield");
    json(AUDIT + "?actor=admin.larkfield&after=" + page.path("next").asString());
    String id = page.path("items").path(0).path("id").asString();
    json(AUDIT + "/entries/" + id);
    text(AUDIT + "/export?subjectId=" + entry.subjectId());

    assertThat(
            owner()
                .queryForList(
                    """
                    select action || ' ' || subject_id || ' ' || role || ' ' || coalesce(after::text, '')
                      from audit_entry where tenant_id = ? order by seq
                    """,
                    String.class,
                    operator))
        .containsExactly(
            "audit.search trail auditor {\"actor\": \"admin.larkfield\"}",
            "audit.read " + id + " auditor ",
            "audit.export trail auditor {\"subjectId\": \"nadia.1\"}");
  }

  @Test
  void aPageMarkFitsOnlyItsOwnFilters() {
    keep(operator, Chains.of(operator, "commerce", 3));
    String mark = json(AUDIT + "?limit=1").path("next").asString();

    assertThat(refused(AUDIT + "?subjectId=nadia.1&after=" + mark).getStatus()).isEqualTo(400);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "?subjectType=user",
        "?actor=",
        "?from=24.12.2026",
        "?from=%2B999999-01-01",
        "?to=-0001-01-01",
        "?from=2026-12-25&to=2026-12-24",
        "?after=made.up",
        "?limit=101",
        "/export?action=",
        "/entries/no-id",
        "?to=",
        "/export?from="
      })
  void whatMakesNoSenseIsRefused(String wrong) {
    assertThat(refused(AUDIT + wrong).getStatus()).isEqualTo(400);
  }

  @Test
  void aFilterMayNotBeLongerThanItsField() {
    assertThat(refused(AUDIT + "?actor=" + "a".repeat(81)).getStatus()).isEqualTo(400);
    assertThat(refused(AUDIT + "?subjectId=" + "a".repeat(201)).getStatus()).isEqualTo(400);
    assertThat(refused(AUDIT + "?actor=%00").getStatus()).isEqualTo(400);
  }

  @Test
  void aSpreadsheetRunsNothingFromTheExport() {
    for (String name :
        List.of("=1+1", "+1", "-1", "@SUM(A1)", "\t=1", "\r=1", "a\"b,c\nd", "ü", "x;=1;y")) {
      insert("a", name, "t", "s", "2026-12-24T10:00:00Z");
    }

    String table = text(AUDIT + "/export");

    assertThat(table)
        .startsWith("\uFEFF\"Time\",\"Service\",\"Number\",\"Person\"")
        .contains("\"'=1+1\"", "\"'+1\"", "\"'-1\"", "\"'@SUM(A1)\"", "\"'\t=1\"", "\"'\r=1\"")
        .contains("\"a\"\"b,c\nd\"", "\"ü\"", "\"x;'=1;y\"");
  }

  @Test
  void theExportHoldsTheNewestTenThousandAndStaysSmallInMemory() {
    owner()
        .update(
            """
            insert into audit_archive (tenant_id, service, seq, id, actor_id, actor_kind, action,
              subject_type, subject_id, at, prev_hash, hash)
            select ?, 'commerce', n, uuidv7(), 'x', 'USER', 'a', 't', 'row ' || n || '.',
              timestamptz '2026-12-01 00:00Z' + n * interval '1 second', '\\x00', '\\x00'
              from generate_series(1, 10050) as n
            """,
            operator);

    String table = text(AUDIT + "/export");

    assertThat(table.lines()).hasSize(10_001);
    assertThat(table).contains("\"row 10050.\"", "\"row 51.\"").doesNotContain("\"row 50.\"");
  }

  @Test
  void aLongPageCostsAsMuchAsAShortOne() {
    keep(operator, Chains.of(operator, "commerce", 1));
    int one = trips.during(() -> json(AUDIT));
    UUID busy = newOperator("UTC");
    keep(busy, Chains.of(busy, "commerce", 60));

    int fifty = trips.during(() -> body(as(busy), AUDIT + "?limit=50"));

    assertThat(fifty).isEqualTo(one);
  }

  private void insert(String action, String actor, String type, String subject, String at) {
    owner()
        .update(
            """
            insert into audit_archive (tenant_id, service, seq, id, actor_id, actor_kind, action,
              subject_type, subject_id, at, prev_hash, hash)
            values (?, 'charging', 1, uuidv7(), ?, 'USER', ?, ?, ?, cast(? as timestamptz), '\\x00', '\\x00')
            """,
            operator,
            actor,
            action,
            type,
            subject,
            Instant.parse(at).toString());
  }

  private RestTestClient as(UUID tenant) {
    String token = LocalServices.identity().staff(tenant, "auditor");
    return client.mutate().defaultHeaders(headers -> headers.setBearerAuth(token)).build();
  }

  private JsonNode json(String address) {
    return body(as(operator), address);
  }

  private static JsonNode body(RestTestClient asker, String address) {
    return asker
        .get()
        .uri(URI.create(address))
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(JsonNode.class)
        .returnResult()
        .getResponseBody();
  }

  private String text(String address) {
    return as(operator)
        .get()
        .uri(address)
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueMatches("Content-Disposition", "attachment; filename=\"audit-trail\\.csv\"")
        .expectBody(String.class)
        .returnResult()
        .getResponseBody();
  }

  private ProblemDetail refused(String address) {
    return as(operator)
        .get()
        .uri(URI.create(address))
        .exchange()
        .expectBody(ProblemDetail.class)
        .returnResult()
        .getResponseBody();
  }

  private static List<String> subjects(JsonNode page) {
    List<String> subjects = new ArrayList<>();
    page.path("items").forEach(item -> subjects.add(item.path("subjectId").asString()));
    return subjects;
  }
}
