package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.TestIdentity;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

@ActiveProfiles("demo")
class DemoCustomersIT extends CustomerTest {

  @Test
  void theCustomersOfTheStoryHaveTheirNumbers() {
    has(
        TestIdentity.LARKFIELD,
        "LK-100001 Mira Thorne",
        "LK-100002 Tobias Wren",
        "LK-100003 Ilse Marquardt",
        "LK-100004 Piet Halloran",
        "LK-100005 Suda Varga",
        "LK-100006 Juno Abel",
        "LK-200001 Brackwater Logistics GmbH",
        "LK-200002 Brackwater Harbour Services GmbH",
        "LK-200003 Brackwater Cold Storage GmbH");
    has(TestIdentity.QUILLON, "QW-100001 Dale Ostrow");

    JsonNode dale = customer(items().getFirst().get("id").asString()).body();
    assertThat(dale.at("/accounts/0/cycleDay").asInt()).isEqualTo(15);
    assertThat(dale.at("/accounts/0/currency").asString()).isEqualTo("USD");
  }

  private void has(UUID tenant, String... expected) {
    operator = tenant;
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(
                        items().stream()
                            .map(
                                item ->
                                    item.get("account").asString()
                                        + " "
                                        + item.get("name").asString())
                            .sorted())
                    .isEqualTo(List.of(expected)));
  }

  private List<JsonNode> items() {
    return agent(HttpMethod.GET, CUSTOMERS, null, null).body().get("items").valueStream().toList();
  }
}
