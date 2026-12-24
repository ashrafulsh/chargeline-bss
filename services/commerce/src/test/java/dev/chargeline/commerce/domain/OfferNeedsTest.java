package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.CUT;
import static dev.chargeline.commerce.domain.Lines.EXTRA_DATA;
import static dev.chargeline.commerce.domain.Lines.EXTRA_LINE;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OfferNeedsTest {

  private final Subscription main = Lines.in(SubscriptionState.ACTIVE, FIELD_35);
  private final Subscription extra = Lines.in(SubscriptionState.ACTIVE, EXTRA_LINE);

  @Test
  void aLineThatNeedsAnOfferHasItOnAnotherLiveLine() {
    assertThat(unmet(main, extra)).isEmpty();
    assertThat(unmet(extra)).containsExactly(extra);
    assertThat(unmet(Lines.in(SubscriptionState.ACTIVE, FIELD_20), extra)).containsExactly(extra);
    assertThat(unmet(Lines.in(SubscriptionState.PENDING_ACTIVE, FIELD_35), extra))
        .containsExactly(extra);
    assertThat(unmet(Lines.in(SubscriptionState.TERMINATED, FIELD_35), extra))
        .containsExactly(extra);
    assertThat(
            unmet(Lines.in(SubscriptionState.SUSPENDED, FIELD_35, SuspensionReason.FRAUD), extra))
        .isEmpty();
  }

  @Test
  void aLineThatIsOverNeedsNothing() {
    assertThat(unmet(Lines.in(SubscriptionState.TERMINATED, EXTRA_LINE))).isEmpty();
    assertThat(unmet(Lines.in(SubscriptionState.CANCELLED, EXTRA_LINE))).isEmpty();
  }

  @Test
  void aLineThatIsNotActiveYetNeedsItAlready() {
    Subscription ordered = Lines.in(SubscriptionState.PENDING_ACTIVE, EXTRA_LINE);

    assertThat(unmet(ordered)).containsExactly(ordered);
    assertThat(unmet(main, ordered)).isEmpty();
  }

  @Test
  void theLineItNeedsCannotEndFirst() {
    Subscription mainEnds = main.terminate(CUT).after();

    assertThat(unmet(mainEnds, extra)).containsExactly(extra);
    assertThat(unmet(mainEnds, extra.terminate(CUT).after())).isEmpty();
    assertThat(unmet(mainEnds, extra.terminate(CUT.plusMillis(1)).after())).hasSize(1);
    assertThat(unmet(main.terminate(CUT).after().end(NOW).after(), extra)).containsExactly(extra);
  }

  @Test
  void aPlanChangeCannotTakeTheOfferAway() {
    assertThat(unmet(main.changeTo(id(), FIELD_20, NOW, NOW).after(), extra))
        .containsExactly(extra);
    assertThat(unmet(main.changeTo(id(), FIELD_20, NOW, CUT).after(), extra))
        .containsExactly(extra);
    assertThat(unmet(main.changeTo(id(), FIELD_20, NOW, CUT).after(), extra.terminate(CUT).after()))
        .isEmpty();
    assertThat(unmet(main.changeTo(id(), FIELD_35, NOW, CUT).after(), extra)).isEmpty();
  }

  @Test
  void anotherLineMayTakeOver() {
    Subscription ends = main.terminate(CUT).after();
    Subscription second =
        Lines.in(SubscriptionState.ACTIVE, FIELD_20).changeTo(id(), FIELD_35, NOW, CUT).after();
    Subscription late =
        Lines.in(SubscriptionState.ACTIVE, FIELD_20)
            .changeTo(id(), FIELD_35, NOW, CUT.plusMillis(1))
            .after();

    assertThat(unmet(ends, second, extra)).isEmpty();
    assertThat(unmet(second, extra, ends)).isEmpty();
    assertThat(unmet(ends, late, extra)).containsExactly(extra);
  }

  @Test
  void anAddOnNeedsThePlanOfItsOwnLine() {
    Subscription withData = main.addOn(id(), EXTRA_DATA, NOW, CUT).after();
    LineItem.Offer pocket = Lines.offer("LK-PRE-10");

    assertThat(unmet(withData)).isEmpty();
    assertThat(unmet(withData.changeTo(id(), pocket, NOW, NOW).after())).hasSize(1);
    assertThat(unmet(withData.changeTo(id(), pocket, NOW, CUT).after())).isEmpty();
    assertThat(unmet(extra.addOn(id(), EXTRA_DATA, NOW, CUT).after(), main)).hasSize(1);
  }

  private static List<Subscription> unmet(Subscription... lines) {
    return OfferNeeds.unmet(List.of(lines), NOW);
  }

  private static UUID id() {
    return UUID.randomUUID();
  }
}
