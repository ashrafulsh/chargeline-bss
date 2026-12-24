package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.CUT;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.commerce.domain.OrderScene.Planned;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderSceneTest {

  private final Subscription line = Lines.in(SubscriptionState.ACTIVE);

  @Test
  void aPlannedChangeIsSeenFromItsDayOn() {
    Subscription planned = after(Orders.change(line, FIELD_35, Start.NEXT_CYCLE), CUT);

    assertThat(planned.offerAt(CUT.minusMillis(1))).contains(FIELD_20);
    assertThat(planned.offerAt(CUT).orElseThrow().code()).isEqualTo("LK-POST-35");
  }

  @Test
  void aPlannedEndIsNotOverBeforeItsDay() {
    Subscription ending = after(Orders.end(line, null), CUT);

    assertThat(ending.state()).isEqualTo(SubscriptionState.PENDING_TERMINATE);
    assertThat(ending.terminateAt()).isEqualTo(CUT);
    assertThat(after(Orders.end(line, null), NOW).state()).isEqualTo(SubscriptionState.TERMINATED);
  }

  @Test
  void aChangeThatIsNoLongerPossibleLeavesTheLineAsItIs() {
    Subscription ending = Lines.in(SubscriptionState.PENDING_TERMINATE);

    assertThat(
            OrderScene.withPlanned(
                List.of(ending),
                List.of(new Planned(Orders.end(ending, null), CUT)),
                Map.of(),
                NOW))
        .containsExactly(ending);
  }

  @Test
  void theOtherLinesStayAsTheyAre() {
    Subscription other = Lines.in(SubscriptionState.ACTIVE, FIELD_35);

    assertThat(
            OrderScene.withPlanned(
                    List.of(other, line),
                    List.of(new Planned(Orders.end(line, null), NOW)),
                    Map.of(),
                    NOW)
                .getFirst())
        .isEqualTo(other);
  }

  private Subscription after(OrderItem item, Instant at) {
    Map<UUID, OfferVersion> offers =
        Map.of(FIELD_35.versionId(), Orders.version(FIELD_35, "MB-300", "35.00", null));
    return OrderScene.withPlanned(List.of(line), List.of(new Planned(item, at)), offers, NOW)
        .getFirst();
  }
}
