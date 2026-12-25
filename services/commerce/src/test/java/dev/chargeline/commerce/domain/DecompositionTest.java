package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.Decomposition.Part;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DecompositionTest {

  private static final UUID ONE = new UUID(1, 1);
  private static final UUID TWO = new UUID(1, 2);
  private static final UUID THREE = new UUID(1, 3);

  @Test
  void aMobileLine() {
    String plan =
        """
        1 RESERVE_RESOURCES READY
        1 CREATE_SUBSCRIPTION PENDING after 1 RESERVE_RESOURCES
        1 NETWORK_ACTIVATE PENDING after 1 CREATE_SUBSCRIPTION
        1 CONFIRM_ACTIVE PENDING after 1 NETWORK_ACTIVATE
        1 NOTIFY PENDING after 1 CONFIRM_ACTIVE""";

    assertThat(plan(part(ONE, OrderAction.ADD, OfferKind.POSTPAID))).isEqualTo(plan);
    assertThat(plan(part(ONE, OrderAction.ADD, OfferKind.PREPAID))).isEqualTo(plan);
  }

  @Test
  void broadband() {
    assertThat(plan(part(ONE, OrderAction.ADD, OfferKind.BROADBAND)))
        .isEqualTo(
            """
            1 CREATE_SUBSCRIPTION READY
            1 NETWORK_ACTIVATE PENDING after 1 CREATE_SUBSCRIPTION
            1 CONFIRM_ACTIVE PENDING after 1 NETWORK_ACTIVATE
            1 NOTIFY PENDING after 1 CONFIRM_ACTIVE""");
  }

  @Test
  void anExtraLineWaitsForTheLineItNeedsAlsoWhenItStandsFirst() {
    assertThat(
            plan(
                new Part(ONE, OrderAction.ADD, OfferKind.POSTPAID, false, false, TWO),
                part(TWO, OrderAction.ADD, OfferKind.POSTPAID)))
        .isEqualTo(
            """
            1 RESERVE_RESOURCES READY
            1 CREATE_SUBSCRIPTION PENDING after 1 RESERVE_RESOURCES and 2 CONFIRM_ACTIVE
            1 NETWORK_ACTIVATE PENDING after 1 CREATE_SUBSCRIPTION
            1 CONFIRM_ACTIVE PENDING after 1 NETWORK_ACTIVATE
            1 NOTIFY PENDING after 1 CONFIRM_ACTIVE
            2 RESERVE_RESOURCES READY
            2 CREATE_SUBSCRIPTION PENDING after 2 RESERVE_RESOURCES
            2 NETWORK_ACTIVATE PENDING after 2 CREATE_SUBSCRIPTION
            2 CONFIRM_ACTIVE PENDING after 2 NETWORK_ACTIVATE
            2 NOTIFY PENDING after 2 CONFIRM_ACTIVE""");
  }

  @Test
  void anExtraLineWaitsForAPlanChangeThatBringsWhatItNeeds() {
    assertThat(
            plan(
                part(ONE, OrderAction.MODIFY, OfferKind.POSTPAID),
                new Part(TWO, OrderAction.ADD, OfferKind.BROADBAND, false, false, ONE)))
        .contains("2 CREATE_SUBSCRIPTION PENDING after 1 APPLY_CHANGE");
  }

  @Test
  void aPlanChangeTellsTheNetworkOnlyAboutAnotherSpeed() {
    assertThat(plan(new Part(ONE, OrderAction.MODIFY, OfferKind.POSTPAID, true, false, null)))
        .isEqualTo(
            """
            1 NETWORK_MODIFY READY
            1 APPLY_CHANGE PENDING after 1 NETWORK_MODIFY
            1 NOTIFY PENDING after 1 APPLY_CHANGE""");
    assertThat(plan(part(ONE, OrderAction.MODIFY, OfferKind.POSTPAID)))
        .isEqualTo(
            """
            1 APPLY_CHANGE READY
            1 NOTIFY PENDING after 1 APPLY_CHANGE""");
  }

  @Test
  void anAddOn() {
    assertThat(plan(part(ONE, OrderAction.ADD, OfferKind.ADDON)))
        .isEqualTo(
            """
            1 APPLY_CHANGE READY
            1 NOTIFY PENDING after 1 APPLY_CHANGE""");
  }

  @Test
  void theWalletPaysBeforeAnythingIsGiven() {
    assertThat(plan(paid(ONE, OfferKind.PREPAID, null)))
        .isEqualTo(
            """
            1 RESERVE_RESOURCES READY
            1 CREATE_SUBSCRIPTION PENDING after 1 RESERVE_RESOURCES
            1 COLLECT_PREPAID PENDING after 1 CREATE_SUBSCRIPTION
            1 NETWORK_ACTIVATE PENDING after 1 COLLECT_PREPAID
            1 CONFIRM_ACTIVE PENDING after 1 NETWORK_ACTIVATE
            1 NOTIFY PENDING after 1 CONFIRM_ACTIVE""");
    assertThat(plan(paid(ONE, OfferKind.ADDON, null)))
        .isEqualTo(
            """
            1 COLLECT_PREPAID READY
            1 APPLY_CHANGE PENDING after 1 COLLECT_PREPAID
            1 NOTIFY PENDING after 1 APPLY_CHANGE""");
  }

  @Test
  void nothingIsPaidBeforeWhatItNeedsIsThere() {
    assertThat(
            plan(
                part(ONE, OrderAction.MODIFY, OfferKind.PREPAID),
                paid(TWO, OfferKind.ADDON, ONE),
                paid(THREE, OfferKind.PREPAID, ONE)))
        .contains(
            "2 COLLECT_PREPAID PENDING after 1 APPLY_CHANGE\n",
            "2 APPLY_CHANGE PENDING after 2 COLLECT_PREPAID\n",
            "3 CREATE_SUBSCRIPTION PENDING after 3 RESERVE_RESOURCES and 1 APPLY_CHANGE\n",
            "3 COLLECT_PREPAID PENDING after 3 CREATE_SUBSCRIPTION\n");
  }

  @Test
  void anotherState() {
    assertThat(plan(part(ONE, OrderAction.SET_STATE, null)))
        .isEqualTo(
            """
            1 APPLY_STATE READY
            1 NETWORK_SET_STATE PENDING after 1 APPLY_STATE
            1 NOTIFY PENDING after 1 NETWORK_SET_STATE""");
  }

  @Test
  void theEndOfALine() {
    assertThat(plan(part(ONE, OrderAction.DELETE, null)))
        .isEqualTo(
            """
            1 NETWORK_DEACTIVATE READY
            1 CONFIRM_TERMINATED PENDING after 1 NETWORK_DEACTIVATE
            1 RELEASE_RESOURCES PENDING after 1 CONFIRM_TERMINATED
            1 NOTIFY PENDING after 1 RELEASE_RESOURCES""");
  }

  @Test
  void aLineThatStaysAsItIsHasNoTask() {
    assertThat(plan(part(ONE, OrderAction.NO_CHANGE, null))).isEmpty();
  }

  @Test
  void aCircleIsFoundAndWhatOnlyLeadsToItIsNot() {
    Part one = new Part(ONE, OrderAction.ADD, OfferKind.POSTPAID, false, false, TWO);
    Part two = new Part(TWO, OrderAction.ADD, OfferKind.POSTPAID, false, false, ONE);
    Part three = new Part(THREE, OrderAction.ADD, OfferKind.POSTPAID, false, false, ONE);

    assertThat(Decomposition.inACircle(List.of(one, two, three)))
        .containsExactlyInAnyOrder(ONE, TWO);
    assertThat(
            Decomposition.inACircle(
                List.of(one, part(TWO, OrderAction.ADD, OfferKind.POSTPAID), three)))
        .isEmpty();
    assertThat(
            Decomposition.inACircle(
                List.of(new Part(ONE, OrderAction.ADD, OfferKind.POSTPAID, false, false, ONE))))
        .containsExactly(ONE);
  }

  private static Part paid(UUID item, OfferKind offer, UUID waitsFor) {
    return new Part(item, OrderAction.ADD, offer, false, true, waitsFor);
  }

  private static Part part(UUID item, OrderAction action, OfferKind offer) {
    return new Part(item, action, offer, false, false, null);
  }

  private static String plan(Part... parts) {
    AtomicLong next = new AtomicLong();
    List<OrderTask> tasks =
        Decomposition.of(List.of(parts), () -> new UUID(2, next.incrementAndGet()));
    return tasks.stream()
        .map(
            task ->
                name(task)
                    + " "
                    + task.state()
                    + (task.dependsOn().isEmpty() ? "" : " after ")
                    + task.dependsOn().stream()
                        .map(before -> name(byId(tasks, before)))
                        .collect(Collectors.joining(" and ")))
        .collect(Collectors.joining("\n"));
  }

  private static OrderTask byId(List<OrderTask> tasks, UUID id) {
    return tasks.stream().filter(task -> task.id().equals(id)).findFirst().orElseThrow();
  }

  private static String name(OrderTask task) {
    return task.itemId().getLeastSignificantBits() + " " + task.kind();
  }
}
