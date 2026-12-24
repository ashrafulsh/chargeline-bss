package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OrderItem.Start;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CartRulesTest {

  private static final UUID LINE = UUID.randomUUID();
  private static final UUID OFFER = FIELD_20.versionId();
  private static final LocalDate DAY = LocalDate.of(2027, 1, 20);

  @Test
  void whatMakesSenseIsNotRefused() {
    Subscription line = Lines.in(SubscriptionState.ACTIVE);

    assertThat(
            faults(
                Orders.add(FIELD_20),
                Orders.add(FIELD_20),
                Orders.broadband("DOCK-1"),
                Orders.addOn(line),
                Orders.change(line, FIELD_35, Start.NEXT_CYCLE),
                Orders.end(line, null),
                Orders.end(line, DAY),
                Orders.same(line),
                item(OrderAction.ADD, null, null, OrderItem.NO_PARTS, Start.NOW, null),
                item(OrderAction.MODIFY, null, LINE, OrderItem.NO_PARTS, Start.NOW, null)))
        .isEmpty();
  }

  @Test
  void everyChangeNamesItsLine() {
    for (OrderAction action :
        List.of(OrderAction.MODIFY, OrderAction.DELETE, OrderAction.NO_CHANGE)) {
      assertThat(faults(item(action, null, null, OrderItem.NO_PARTS, Start.NOW, null)))
          .containsExactly("line.missing /items/0/subscriptionId");
    }
  }

  @Test
  void onlyANewLineTakesParts() {
    Parts all = new Parts(UUID.randomUUID(), UUID.randomUUID(), "DOCK-1");

    assertThat(
            faults(
                item(OrderAction.ADD, OFFER, LINE, all, Start.NOW, null),
                item(OrderAction.DELETE, OFFER, LINE, all, Start.NOW, null)))
        .containsExactly(
            "number.not-needed /items/0/numberId",
            "sim.not-needed /items/0/simId",
            "access.not-needed /items/0/accessRef",
            "offer.not-needed /items/1/offeringVersionId",
            "number.not-needed /items/1/numberId",
            "sim.not-needed /items/1/simId",
            "access.not-needed /items/1/accessRef");
  }

  @Test
  void aNumberAndACardAreInOneItemOnly() {
    UUID number = UUID.randomUUID();
    UUID card = UUID.randomUUID();

    assertThat(
            faults(
                Orders.add(FIELD_20, new Parts(number, card, null)),
                Orders.add(FIELD_20, new Parts(number, null, null)),
                Orders.add(FIELD_20, new Parts(null, card, null))))
        .containsExactly("number.twice /items/1/numberId", "sim.twice /items/2/simId");
  }

  @Test
  void onlySomeChangesHaveADay() {
    assertThat(
            faults(
                item(OrderAction.ADD, OFFER, LINE, OrderItem.NO_PARTS, Start.NEXT_CYCLE, null),
                item(OrderAction.DELETE, null, LINE, OrderItem.NO_PARTS, Start.NEXT_CYCLE, null),
                item(OrderAction.MODIFY, OFFER, LINE, OrderItem.NO_PARTS, Start.ON_DATE, DAY)))
        .containsExactly(
            "when.not-possible /items/0/when",
            "when.not-possible /items/1/when",
            "on.not-possible /items/2/on");
  }

  @Test
  void anAccessThatCannotBeOneIsRefused() {
    assertThat(
            faults(
                Orders.broadband("D".repeat(40)),
                Orders.broadband("D".repeat(41)),
                Orders.broadband("DOCK 1")))
        .containsExactly("access.invalid /items/1/accessRef", "access.invalid /items/2/accessRef");
  }

  @Test
  void aLastDayIsInThisCentury() {
    Subscription line = Lines.in(SubscriptionState.ACTIVE);

    assertThat(
            faults(
                Orders.end(line, LocalDate.of(1999, 12, 31)),
                Orders.end(line, LocalDate.of(2000, 1, 1)),
                Orders.end(line, LocalDate.of(2099, 12, 31)),
                Orders.end(line, LocalDate.of(2100, 1, 1))))
        .containsExactly("on.invalid /items/0/on", "on.invalid /items/3/on");
  }

  private static OrderItem item(
      OrderAction action, UUID offer, UUID line, Parts parts, Start start, LocalDate on) {
    return new OrderItem(UUID.randomUUID(), action, offer, line, parts, start, on);
  }

  private static List<String> faults(OrderItem... items) {
    return CartRules.check(List.of(items)).stream()
        .map(fault -> fault.code() + " " + fault.pointer())
        .toList();
  }
}
