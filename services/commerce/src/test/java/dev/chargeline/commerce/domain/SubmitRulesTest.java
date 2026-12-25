package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.EXTRA_LINE;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static dev.chargeline.commerce.domain.Orders.FIBRE;
import static dev.chargeline.commerce.domain.Orders.add;
import static dev.chargeline.commerce.domain.Orders.addOn;
import static dev.chargeline.commerce.domain.Orders.broadband;
import static dev.chargeline.commerce.domain.Orders.change;
import static dev.chargeline.commerce.domain.Orders.end;
import static dev.chargeline.commerce.domain.Orders.same;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.chargeline.commerce.domain.Decomposition.Part;
import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OrderItem.Start;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SubmitRulesTest {

  private static final Offer NEEDS_B = Lines.offer("A", "B");
  private static final Offer NEEDS_A = Lines.offer("B", "A");
  private static final Offer NEEDS_ITSELF = Lines.offer("SELF", "SELF");

  private final Subscription main = Lines.in(SubscriptionState.ACTIVE, FIELD_35);
  private final Subscription small = Lines.in(SubscriptionState.ACTIVE, FIELD_20);
  private final Subscription extra = Lines.in(SubscriptionState.ACTIVE, EXTRA_LINE);

  enum Wrong {
    EMPTY("order.empty /items"),
    NOTHING_CHANGES("order.nothing-to-change /items"),
    OFFER_UNKNOWN("offer.not-sellable /items/0/offeringVersionId"),
    OFFER_OF_ANOTHER_KIND("offer.wrong-kind /items/0/offeringVersionId"),
    NO_NUMBER("number.missing /items/0/numberId"),
    NO_CARD("sim.missing /items/0/simId"),
    HOLD_ON_NUMBER_OVER("number.reservation-expired /items/0/numberId"),
    HOLD_ON_CARD_OVER("sim.reservation-expired /items/0/simId"),
    ACCESS_IN_USE("access.not-available /items/0/accessRef"),
    LINE_UNKNOWN("line.unknown /items/0/subscriptionId"),
    LINE_IS_OVER("line.unknown /items/0/subscriptionId"),
    LINE_ENDS("line.not-allowed /items/0/subscriptionId"),
    CHANGED_TWICE("line.twice /items/1/subscriptionId"),
    SAME_OFFER("offer.same /items/0/offeringVersionId"),
    END_IN_THE_PAST("on.past /items/0/on"),
    NEEDS_ANOTHER("offer.dependency /items/0/offeringVersionId"),
    TAKES_AWAY("offer.dependency /items/0/subscriptionId"),
    NEEDS_ITSELF("offer.dependency /items/0/offeringVersionId"),
    TOO_YOUNG("customer.too-young /accountId");

    private final String fault;

    Wrong(String fault) {
      this.fault = fault;
    }
  }

  @ParameterizedTest
  @EnumSource
  void aWrongOrderIsRefusedWithThePlaceOfTheFault(Wrong wrong) {
    assertThat(faults(check(wrong))).containsExactly(wrong.fault);
  }

  private SubmitRules.Result check(Wrong wrong) {
    Parts parts = Orders.parts();
    UUID number = parts.numberId();
    UUID card = parts.simId();
    return switch (wrong) {
      case EMPTY -> check(List.of());
      case NOTHING_CHANGES -> check(List.of(small), same(small));
      case OFFER_UNKNOWN -> check(List.of(), add(Lines.offer("NOWHERE")));
      case OFFER_OF_ANOTHER_KIND -> check(List.of(), add(Orders.POCKET));
      case NO_NUMBER -> check(List.of(), add(FIELD_20, new Parts(null, card, null)));
      case NO_CARD -> check(List.of(), add(FIELD_20, new Parts(number, null, null)));
      case HOLD_ON_NUMBER_OVER -> with(true, Set.of(card), List.of(), add(FIELD_20, parts));
      case HOLD_ON_CARD_OVER -> with(true, Set.of(number), List.of(), add(FIELD_20, parts));
      case ACCESS_IN_USE -> check(List.of(), broadband("TAKEN-1"));
      case LINE_UNKNOWN -> check(List.of(), change(small, FIELD_35, Start.NOW));
      case LINE_IS_OVER -> {
        Subscription over = Lines.in(SubscriptionState.TERMINATED);
        yield check(List.of(over), change(over, FIELD_35, Start.NOW));
      }
      case LINE_ENDS -> {
        Subscription ends = Lines.in(SubscriptionState.PENDING_TERMINATE);
        yield check(List.of(ends), change(ends, FIELD_35, Start.NOW));
      }
      case CHANGED_TWICE ->
          check(List.of(small), change(small, FIELD_35, Start.NOW), end(small, null));
      case SAME_OFFER -> check(List.of(small), change(small, FIELD_20, Start.NOW));
      case END_IN_THE_PAST -> check(List.of(small), end(small, LocalDate.of(2027, 1, 15)));
      case NEEDS_ANOTHER -> check(List.of(small), add(EXTRA_LINE));
      case TAKES_AWAY -> check(List.of(main, extra), change(main, FIELD_20, Start.NEXT_CYCLE));
      case NEEDS_ITSELF -> check(List.of(), add(NEEDS_ITSELF));
      case TOO_YOUNG -> with(false, null, List.of(), add(FIELD_20));
    };
  }

  @Test
  void threeFaultsAreToldAtOnce() {
    assertThat(
            faults(
                check(
                    List.of(small),
                    add(FIELD_20, new Parts(null, null, null)),
                    change(small, FIELD_20, Start.NOW))))
        .containsExactly(
            "number.missing /items/0/numberId",
            "sim.missing /items/0/simId",
            "offer.same /items/1/offeringVersionId");
  }

  @Test
  void aWaitingChangeTakesTheOfferAwayFromANewExtraLine() {
    Subscription changes = main.changeTo(UUID.randomUUID(), FIELD_20, NOW, Lines.CUT).after();

    assertThat(faults(check(List.of(changes), add(EXTRA_LINE))))
        .containsExactly("offer.dependency /items/0/offeringVersionId");
  }

  @Test
  void aCircleOfNeedsIsRefusedAtEachItem() {
    assertThat(faults(check(List.of(), add(NEEDS_B), add(NEEDS_A))))
        .containsExactly(
            "order.circle /items/0/offeringVersionId", "order.circle /items/1/offeringVersionId");
  }

  @Test
  void twoItemsCannotUseOneAccess() {
    assertThat(faults(check(List.of(), broadband("DOCK-1"), broadband("DOCK-1"))))
        .containsExactly("access.not-available /items/1/accessRef");
  }

  @Test
  void aRightOrderHasNoFaultAndSaysWhatWaitsForWhat() {
    OrderItem first = add(FIELD_35);
    OrderItem second = add(EXTRA_LINE);
    OrderItem third = add(EXTRA_LINE);
    SubmitRules.Result result = check(List.of(small), first, second, third);

    assertThat(faults(result)).isEmpty();
    assertThat(result.parts())
        .containsExactly(
            new Part(first.id(), OrderAction.ADD, OfferKind.POSTPAID, false, false, null),
            new Part(second.id(), OrderAction.ADD, OfferKind.POSTPAID, false, false, first.id()),
            new Part(third.id(), OrderAction.ADD, OfferKind.POSTPAID, false, false, first.id()));
  }

  @Test
  void anExtraLineBesideTheLineItNeedsWaitsForNothing() {
    OrderItem second = add(FIELD_35);
    OrderItem first = add(EXTRA_LINE);

    assertThat(check(List.of(main), first, second).parts().getFirst().waitsFor()).isNull();
  }

  @Test
  void anExtraLineMayWaitForAPlanChangeOfTheSameOrder() {
    OrderItem change = change(small, FIELD_35, Start.NOW);
    SubmitRules.Result result = check(List.of(small), add(EXTRA_LINE), change);

    assertThat(faults(result)).isEmpty();
    assertThat(result.parts().getFirst().waitsFor()).isEqualTo(change.id());
    assertThat(
            faults(
                check(List.of(small), add(EXTRA_LINE), change(small, FIELD_35, Start.NEXT_CYCLE))))
        .containsExactly("offer.dependency /items/0/offeringVersionId");
  }

  @Test
  void aPlanChangeAndAnAddOnGoTogether() {
    SubmitRules.Result result =
        check(List.of(small), change(small, FIELD_35, Start.NOW), addOn(small));

    assertThat(faults(result)).isEmpty();
    assertThat(result.parts())
        .extracting(Part::action, Part::offer, Part::otherProfile)
        .containsExactly(
            tuple(OrderAction.MODIFY, OfferKind.POSTPAID, true),
            tuple(OrderAction.ADD, OfferKind.ADDON, false));
  }

  @Test
  void anAddOnWaitsForThePlanItNeeds() {
    Subscription other = Lines.in(SubscriptionState.ACTIVE, Lines.offer("LK-POST-50"));
    OrderItem change = change(other, FIELD_35, Start.NOW);
    SubmitRules.Result result = check(List.of(other), change, addOn(other));

    assertThat(faults(result)).isEmpty();
    assertThat(result.parts().getLast().waitsFor()).isEqualTo(change.id());
    assertThat(
            faults(check(List.of(other), change(other, FIELD_35, Start.NEXT_CYCLE), addOn(other))))
        .containsExactly("offer.dependency /items/1/offeringVersionId");
  }

  @Test
  void aLineThatEndsGetsNoAddOn() {
    assertThat(faults(check(List.of(small), end(small, null), addOn(small))))
        .containsExactly("line.twice /items/1/subscriptionId");
    assertThat(faults(check(List.of(small), addOn(small), end(small, null))))
        .containsExactly("line.twice /items/1/subscriptionId");
  }

  @Test
  void anotherChangeThatWaitsIsNamed() {
    Subscription waits = small.changeTo(UUID.randomUUID(), FIELD_35, NOW, Lines.CUT).after();

    assertThat(faults(check(List.of(waits), change(waits, FIELD_35, Start.NOW))))
        .containsExactly("line.change-waiting /items/0/subscriptionId");
  }

  @Test
  void bothLinesMayEndTogether() {
    LocalDate day = LocalDate.of(2027, 1, 20);

    assertThat(faults(check(List.of(main, extra), end(main, day), end(extra, day)))).isEmpty();
    assertThat(faults(check(List.of(main, extra), end(main, null), end(extra, null)))).isEmpty();
    assertThat(faults(check(List.of(main, extra), end(main, day))))
        .containsExactly("offer.dependency /items/0/subscriptionId");
  }

  @Test
  void whatWasWrongBeforeTheOrderIsNotItsFault() {
    assertThat(
            faults(
                check(List.of(extra, small), change(small, Lines.offer("LK-POST-50"), Start.NOW))))
        .isEmpty();
  }

  @Test
  void aCustomerOfAnyAgeMayPayBefore() {
    OrderItem pocket = add(Orders.POCKET);
    OrderScene scene = Orders.scene(AccountKind.PREPAID, false, null, List.of(), NOW, pocket);

    assertThat(faults(SubmitRules.check(scene, List.of(pocket)))).isEmpty();
  }

  @Test
  void onlyAWalletPaysAOneTimePriceAtOnce() {
    Subscription pocket = Lines.in(SubscriptionState.ACTIVE, Orders.POCKET);
    OrderItem more = Orders.addOn(pocket);
    OrderItem line = add(Orders.POCKET);
    Subscription older = Lines.in(SubscriptionState.ACTIVE, Orders.OLD_POCKET);
    OrderItem other = change(older, Orders.POCKET, Start.NOW);

    assertThat(isPaid(AccountKind.PREPAID, pocket, more)).isTrue();
    assertThat(isPaid(AccountKind.POSTPAID, pocket, more)).isFalse();
    assertThat(isPaid(AccountKind.PREPAID, pocket, line)).isFalse();
    assertThat(isPaid(AccountKind.PREPAID, older, other)).isFalse();
    assertThat(isPaid(AccountKind.PREPAID, pocket, end(pocket, null))).isFalse();
  }

  private static boolean isPaid(AccountKind kind, Subscription line, OrderItem item) {
    OrderScene scene = Orders.scene(kind, true, null, List.of(line), NOW, item);
    return SubmitRules.check(scene, List.of(item)).parts().getFirst().paidFromTheWallet();
  }

  @Test
  void aBroadbandLineNeedsNoHold() {
    assertThat(faults(with(true, Set.of(), List.of(), broadband("DOCK-1")))).isEmpty();
    assertThat(check(List.of(), broadband("DOCK-1")).parts().getFirst().offer())
        .isEqualTo(FIBRE.kind());
  }

  private static SubmitRules.Result check(List<Subscription> lines, OrderItem... items) {
    return with(true, null, lines, items);
  }

  private static SubmitRules.Result with(
      boolean ofAge, Set<UUID> held, List<Subscription> lines, OrderItem... items) {
    return SubmitRules.check(
        Orders.scene(AccountKind.POSTPAID, ofAge, held, lines, NOW, items), List.of(items));
  }

  private static List<String> faults(SubmitRules.Result result) {
    return result.faults().stream().map(fault -> fault.code() + " " + fault.pointer()).toList();
  }
}
