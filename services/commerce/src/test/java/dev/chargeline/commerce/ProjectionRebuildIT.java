package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.EventContract;
import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class ProjectionRebuildIT extends LineTest {

  private static final List<String> TYPES =
      List.of(
          "subscription.activated",
          "subscription.changed",
          "subscription.suspended",
          "subscription.resumed",
          "subscription.terminated");

  @Test
  void aCopyFromTheExportAndTheEventsIsTheTruth() throws Exception {
    stock(20);
    List<Answer> lines = IntStream.range(0, 20).mapToObj(place -> line()).toList();
    Map<String, JsonNode> copy = new HashMap<>();

    try (ExecutorService people = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Answer>> changes =
          lines.stream().map(line -> people.submit(() -> fiveChanges(line))).toList();
      exported("subscriptions", 3).forEach(line -> keep(copy, line));
      for (Future<Answer> change : changes) {
        assertThat(change.get().tag()).isEqualTo("\"8\"");
      }
    }
    await()
        .atMost(Duration.ofSeconds(60))
        .until(() -> count("select count(*) from outbox_event where published_at is null") == 0);
    events(operator).stream()
        .map(event -> JSON.readTree(event.value()))
        .filter(event -> TYPES.contains(event.get("type").asString()))
        .forEach(event -> keep(copy, event.get("data")));

    Map<String, JsonNode> truth = new HashMap<>();
    exported("subscriptions", 500).forEach(line -> keep(truth, line));
    assertThat(truth).hasSize(20);
    assertThat(copy).isEqualTo(truth);
  }

  @Test
  void anExportHasTheFieldsOfTheEventAndLeavesOutWhatNeverWorked() {
    Answer line = line();
    fiveChanges(line);
    owner()
        .update(
            """
            insert into subscription (id, tenant_id, row_version, billing_account_id, customer_id, state,
                                      access_ref, created_at)
            select uuidv7(), tenant_id, 2, billing_account_id, customer_id, 'CANCELLED', 'FTTH-1', now()
              from subscription where id = ?::uuid
            """,
            line.id());

    List<JsonNode> lines = exported("subscriptions", 500);
    assertThat(lines).hasSize(1);
    assertThat(lines.getFirst().get("supi").asString()).isEqualTo("imsi-999700000000000");
    EventContract.check(
        "subscription.changed",
        1,
        ((ObjectNode) lines.getFirst())
            .deepCopy()
            .put("effectiveAt", "2027-01-10T09:00:00Z")
            .put("effectiveLocalDate", "2027-01-10"));
    List<JsonNode> accounts = exported("accounts", 500);
    assertThat(accounts).hasSize(1);
    EventContract.check("account.changed", 1, accounts.getFirst());
  }

  @Test
  void onlyTheServicesReadTheExport() {
    String path = "/internal/" + operator + "/export/subscriptions";

    for (String service : List.of("svc-charging", "svc-mediation", "svc-billing", "svc-insight")) {
      assertThat(get(LocalServices.identity().withoutTenant(service), path)).isEqualTo(200);
    }
    for (String token :
        List.of(
            LocalServices.identity().withoutTenant("svc-commerce"),
            LocalServices.identity().withoutTenant("platform-admin"),
            as("tenant-admin"),
            as("svc-charging"))) {
      assertThat(get(token, path)).isEqualTo(403);
    }
    assertThat(
            get(
                LocalServices.identity().withoutTenant("svc-charging"),
                "/internal/" + UUID.randomUUID() + "/export/accounts"))
        .isEqualTo(403);
  }

  private Answer fiveChanges(Answer line) {
    Answer now = planChange(line, field35, "NOW");
    now = act(now, "suspend", "{\"reason\":\"CUSTOMER\"}");
    now = act(now, "resume", "{\"reason\":\"CUSTOMER\"}");
    now = act(now, "terminate", "{\"on\":\"2027-02-01\"}");
    return act(now, "terminate/withdraw", null);
  }

  private int get(String token, String path) {
    return callWith(token, HttpMethod.GET, path, null, null).status();
  }

  private List<JsonNode> exported(String kind, int size) {
    List<JsonNode> found = new ArrayList<>();
    String path = "/internal/" + operator + "/export/" + kind + "?limit=" + size;
    String after = "";
    do {
      Answer page =
          callWith(
              LocalServices.identity().withoutTenant("svc-charging"),
              HttpMethod.GET,
              path + after,
              null,
              null);
      assertThat(page.status()).as(String.valueOf(page.body())).isEqualTo(200);
      page.body().get("items").forEach(found::add);
      after = page.body().has("next") ? "&after=" + page.body().get("next").asString() : null;
    } while (after != null);
    return found;
  }

  private static void keep(Map<String, JsonNode> copy, JsonNode line) {
    ObjectNode facts = ((ObjectNode) line).deepCopy();
    facts.remove(List.of("effectiveAt", "effectiveLocalDate"));
    copy.merge(
        line.get("subscriptionId").asString(),
        facts,
        (old, now) -> now.get("version").asLong() > old.get("version").asLong() ? now : old);
  }
}
