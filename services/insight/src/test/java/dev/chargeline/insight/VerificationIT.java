package dev.chargeline.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

class VerificationIT extends InsightTest {

  private static final String AUDIT = "/api/insight/v1/audit";

  @Test
  void aWholeTrailIsReportedForEveryService() {
    keep(operator, Chains.of(operator, "commerce", 2_300));
    keep(operator, Chains.of(operator, "billing", 1));

    JsonNode result = verified();

    assertThat(withoutItsOwn(result))
        .isEqualTo(
            tree(
                """
            [{"service":"billing","entries":1},{"service":"commerce","entries":2300}]"""));
    assertThat(result.has("finishedAt")).isTrue();
  }

  @Test
  void aChangeInTheArchiveIsFoundAtItsNumber() {
    keep(operator, Chains.of(operator, "commerce", 5));
    owner()
        .update(
            "update audit_archive set reason = 'nothing to see' where tenant_id = ? and seq = 2",
            operator);

    assertThat(chain())
        .isEqualTo(
            tree(
                """
                {"service":"commerce","entries":1,"brokenAt":2,"fault":"CHANGED"}"""));
  }

  @Test
  void aMissingEndIsFound() {
    keep(operator, Chains.of(operator, "commerce", 5));
    owner().update("delete from audit_archive where tenant_id = ? and seq > 3", operator);

    assertThat(chain())
        .isEqualTo(
            tree(
                """
                {"service":"commerce","entries":3,"brokenAt":4,"fault":"GAP"}"""));
  }

  @Test
  void anEntryThatBelongsToNoChainIsFound() {
    keep(operator, Chains.of(operator, "commerce", 3));
    for (String forged : List.of("commerce 900", "commerce 1000", "gateway 7")) {
      owner()
          .update(
              """
              insert into audit_archive (tenant_id, service, seq, id, actor_id, actor_kind, action,
                subject_type, subject_id, at, prev_hash, hash)
              values (?, split_part(?, ' ', 1), split_part(?, ' ', 2)::bigint, uuidv7(), 'x', 'USER',
                'a', 't', 's', now(), '\\x00', '\\x00')
              """,
              operator,
              forged,
              forged);
    }

    assertThat(withoutItsOwn(verified()))
        .isEqualTo(
            tree(
                """
                [{"service":"commerce","entries":3,"brokenAt":900,"fault":"STRAY"},
                 {"service":"gateway","entries":0,"brokenAt":7,"fault":"STRAY"}]"""));
  }

  @Test
  void whatWasFoundOnArrivalIsNotForgotten() {
    keep(operator, Chains.of(operator, "commerce", 3));
    keep(operator, Chains.of(operator, "commerce", 1));
    owner()
        .update(
            """
            delete from audit_archive a using audit_archive b
             where a.tenant_id = ? and b.tenant_id = a.tenant_id and b.seq = a.seq and a.id > b.id
            """,
            operator);

    assertThat(chain().path("brokenAt").asLong()).isOne();
    assertThat(chain().path("fault").asString()).isEqualTo("REPEATED");
  }

  @Test
  void aCheckLeavesAnEntryAndBelongsToItsOperator() {
    String id = verified().path("id").asString();

    assertThat(
            owner()
                .queryForObject(
                    "select action || ' ' || subject_id from audit_entry where tenant_id = ?",
                    String.class,
                    operator))
        .isEqualTo("audit.verify trail");
    as(newOperator("UTC"))
        .get()
        .uri(AUDIT + "/verifications/" + id)
        .exchange()
        .expectStatus()
        .isNotFound();
  }

  private static JsonNode tree(String json) {
    return JsonMapper.shared().readTree(json);
  }

  private static JsonNode withoutItsOwn(JsonNode result) {
    ArrayNode chains = JsonMapper.shared().createArrayNode();
    result
        .path("chains")
        .forEach(
            chain -> {
              if (!chain.path("service").asString().equals("insight")) {
                chains.add(chain);
              }
            });
    return chains;
  }

  private JsonNode chain() {
    for (JsonNode chain : verified().path("chains")) {
      if (chain.path("service").asString().equals("commerce")) {
        return chain;
      }
    }
    throw new AssertionError("no chain of commerce");
  }

  private JsonNode verified() {
    String id =
        as(operator)
            .post()
            .uri(AUDIT + "/verify")
            .exchange()
            .expectStatus()
            .isAccepted()
            .expectBody(JsonNode.class)
            .returnResult()
            .getResponseBody()
            .path("id")
            .asString();
    return await().atMost(PATIENCE).until(() -> read(id), result -> result.has("finishedAt"));
  }

  private JsonNode read(String id) {
    return as(operator)
        .get()
        .uri(AUDIT + "/verifications/" + id)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(JsonNode.class)
        .returnResult()
        .getResponseBody();
  }

  private RestTestClient as(UUID tenant) {
    String token = LocalServices.identity().staff(tenant, "auditor");
    return client.mutate().defaultHeaders(headers -> headers.setBearerAuth(token)).build();
  }
}
