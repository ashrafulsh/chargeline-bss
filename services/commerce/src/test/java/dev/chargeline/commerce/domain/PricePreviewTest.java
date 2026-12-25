package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.EXTRA_LINE;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.chargeline.commerce.domain.OrderItem.Start;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PricePreviewTest {

  private final Subscription small = Lines.in(SubscriptionState.ACTIVE, FIELD_20);

  @Test
  void aNewLineCostsTheDaysThatAreLeft() {
    PricePreview preview = preview(1, NOW, Orders.add(FIELD_20));

    assertThat(preview.rows())
        .extracting(PricePreview.Row::from, PricePreview.Row::until)
        .containsExactly(tuple(LocalDate.of(2027, 1, 16), LocalDate.of(2027, 2, 1)));
    assertThat(text(preview)).isEqualTo("now 10.32 (12.38) monthly 20.00 (24.00)");
  }

  @Test
  void aShortMonthHasItsOwnDays() {
    assertThat(text(preview(31, Instant.parse("2027-02-10T10:00:00Z"), Orders.add(EXTRA_LINE))))
        .isEqualTo("now 6.43 (7.72) monthly 10.00 (12.00)");
  }

  @Test
  void theDayIsTheOneInTheZoneOfTheAccount() {
    assertThat(text(preview(1, Instant.parse("2027-01-31T22:59:59Z"), Orders.add(FIELD_20))))
        .isEqualTo("now 0.65 (0.78) monthly 20.00 (24.00)");
    assertThat(text(preview(1, Instant.parse("2027-01-31T23:00:00Z"), Orders.add(FIELD_20))))
        .isEqualTo("now 20.00 (24.00) monthly 20.00 (24.00)");
  }

  @Test
  void aPlanChangeGivesTheRestOfTheOldOneBack() {
    assertThat(text(preview(1, NOW, Orders.change(small, FIELD_35, Start.NOW))))
        .isEqualTo("now 7.74 (9.29) monthly 35.00 (42.00)");
    assertThat(text(preview(1, NOW, Orders.change(small, FIELD_35, Start.NEXT_CYCLE))))
        .isEqualTo("now 0.00 (0.00) monthly 35.00 (42.00)");
  }

  @Test
  void anAddOnIsPaidOnce() {
    assertThat(text(preview(1, NOW, Orders.addOn(small))))
        .isEqualTo("now 4.99 (5.99) monthly 0.00 (0.00)");
  }

  @Test
  void aOneTimePriceIsNeverSplit() {
    assertThat(text(preview(1, NOW, Orders.broadband("DOCK-1"))))
        .isEqualTo("now 64.48 (77.38) monthly 29.99 (35.99)");
  }

  @Test
  void theEndGivesTheDaysAfterItBack() {
    assertThat(text(preview(1, NOW, Orders.end(small, null))))
        .isEqualTo("now -10.32 (-12.38) monthly 0.00 (0.00)");
    assertThat(text(preview(1, NOW, Orders.end(small, LocalDate.of(2027, 1, 20)))))
        .isEqualTo("now -7.10 (-8.52) monthly 0.00 (0.00)");
    assertThat(text(preview(1, NOW, Orders.end(small, LocalDate.of(2027, 1, 31)))))
        .isEqualTo("now 0.00 (0.00) monthly 0.00 (0.00)");
    assertThat(text(preview(1, NOW, Orders.end(small, LocalDate.of(2027, 3, 5)))))
        .isEqualTo("now 0.00 (0.00) monthly 0.00 (0.00)");
  }

  @Test
  void theTotalIsTheSumOfTheRows() {
    PricePreview preview =
        preview(1, NOW, Orders.add(FIELD_35), Orders.add(EXTRA_LINE), Orders.add(EXTRA_LINE));

    assertThat(preview.rows()).hasSize(3);
    assertThat(text(preview)).isEqualTo("now 28.38 (34.05) monthly 55.00 (66.00)");
  }

  @Test
  void anItemWithoutAnOfferOrAChangeHasNoRowYet() {
    OrderItem unfinished =
        new OrderItem(
            UUID.randomUUID(), OrderAction.ADD, null, null, OrderItem.NO_PARTS, Start.NOW, null);

    PricePreview preview = preview(1, NOW, unfinished, Orders.same(small), Orders.add(FIELD_20));

    assertThat(preview.rows()).hasSize(1);
    assertThat(text(preview)).isEqualTo("now 10.32 (12.38) monthly 20.00 (24.00)");
  }

  @Test
  void theSameAmountsAskTheSameWhateverTheDay() {
    OrderItem atOnce = Orders.add(EXTRA_LINE);
    OrderItem later = Orders.change(small, FIELD_35, Start.NEXT_CYCLE);
    PricePreview shown = preview(1, NOW, later);

    assertThat(preview(5, NOW, later)).isNotEqualTo(shown);
    assertThat(preview(5, NOW, later).asksTheSameAs(shown)).isTrue();
    assertThat(preview(1, NOW, atOnce).asksTheSameAs(shown)).isFalse();
    assertThat(
            preview(1, Instant.parse("2027-01-17T10:00:00Z"), atOnce)
                .asksTheSameAs(preview(1, NOW, atOnce)))
        .isFalse();
  }

  private PricePreview preview(int cycleDay, Instant now, OrderItem... items) {
    OrderScene scene =
        Orders.scene(
            Orders.account(AccountKind.POSTPAID, cycleDay), true, Set.of(), List.of(small), now);
    return PricePreview.of(
        scene,
        List.of(items),
        (net, category) -> net.multiply(new BigDecimal("1.20")).setScale(2, RoundingMode.HALF_UP));
  }

  private static String text(PricePreview preview) {
    return "now %s (%s) monthly %s (%s)"
        .formatted(
            preview.now().net(),
            preview.now().gross(),
            preview.monthly().net(),
            preview.monthly().gross());
  }
}
