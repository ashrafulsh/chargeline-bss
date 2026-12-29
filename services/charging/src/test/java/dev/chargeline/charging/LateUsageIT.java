package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.charging.application.Markers;
import dev.chargeline.platform.core.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class LateUsageIT extends CorrectionScenes {

  private static final Instant END = Instant.parse("2027-01-31T22:50:00Z");

  @Autowired private Markers markers;

  @Test
  void theMarkerPartsWhatIsOnTimeFromWhatIsLate() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    itIs("2027-02-01T02:00:00Z");
    arrives(usage(line, "early", 10, STEP, END.minusSeconds(60), END));
    itIs("2027-02-01T04:59:59Z");
    mark();
    assertThat(sent("cutoff.reached"))
        .noneMatch(marker -> marker.get("periodEnd").asString().equals("2027-02-01"));

    itIs("2027-02-01T05:00:01Z");
    mark();
    mark();
    List<JsonNode> february =
        await().atMost(PATIENCE).until(this::markersOnTheirWay, all -> all.size() == 12);
    itIs("2027-02-01T08:00:00Z");
    arrives(usage(line, "late", 10, STEP, END.minusSeconds(30), END.plusSeconds(1)));

    assertThat(february)
        .allMatch(marker -> marker.get("chargeCount").asInt() == 1)
        .allMatch(marker -> marker.get("netSum").asString().equals("0.001000"))
        .allMatch(marker -> marker.get("cycleDay").asInt() == 1)
        .allMatch(marker -> marker.get("periodStart").asString().equals("2027-01-01"));
    JsonNode items = get(tomas, API + "/usage?accountId=" + accountOf(line)).body().get("items");
    assertThat(items)
        .extracting(item -> item.get("late").asBoolean() + " " + item.get("periodStart").asString())
        .containsExactly("true 2027-01-01", "false 2027-01-01");
    everythingAddsUp();
  }

  @Test
  void aMarkerThatWasNeverWrittenCountsAsWaiting() throws Exception {
    itIs("2027-02-01T05:00:01Z");
    mark();
    await().atMost(PATIENCE).until(this::markersOnTheirWay, all -> all.size() == 12);
    assertThat(TenantContext.call(operator, markers::waiting)).isZero();

    itIs("2027-02-02T06:00:00Z");

    assertThat(TenantContext.call(operator, markers::waiting)).isEqualTo(Duration.ofHours(1));
  }

  private List<JsonNode> markersOnTheirWay() {
    return sent("cutoff.reached").stream()
        .filter(marker -> marker.get("periodEnd").asString().equals("2027-02-01"))
        .filter(marker -> marker.hasNonNull("chargeCount"))
        .toList();
  }

  private void mark() {
    TenantContext.call(
        operator,
        () -> {
          markers.workForOne();
          return null;
        });
  }
}
