package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.TestIdentity;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("demo")
class DemoCatalogIT extends CatalogTest {

  @Test
  void bothOperatorsSellTheirOffersFromTheFirstMinute() {
    sells(
        TestIdentity.LARKFIELD,
        "LK-ADD-5G",
        "LK-BB-250",
        "LK-LINE-10",
        "LK-POST-20",
        "LK-POST-35",
        "LK-PRE-10");
    sells(TestIdentity.QUILLON, "QW-UNL-25");

    operator = TestIdentity.LARKFIELD;
    assertThat(read(SELLABLE + "?at=2026-06-30T22:00:00Z&channel=PARTNER&segment=BUSINESS").codes())
        .hasSize(6);
    assertThat(read(SELLABLE + "?at=2026-06-30T21:59:59Z").codes()).isEmpty();
  }

  private void sells(UUID tenant, String... codes) {
    operator = tenant;
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(
            () ->
                assertThat(read(OFFERINGS + "?state=PUBLISHED").codes()).isEqualTo(List.of(codes)));
  }
}
