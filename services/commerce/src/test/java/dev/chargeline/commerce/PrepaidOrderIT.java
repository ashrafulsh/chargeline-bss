package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestCharging.Fate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class PrepaidOrderIT extends PrepaidCase {

  @Test
  void theWalletPaysBeforeTheNetworkHearsOfTheLine() {
    charging.decides(
        call -> {
          assertThat(network.kinds()).isEmpty();
          return Fate.HEARD;
        });

    Answer order = newPrepaidLine();
    settle();

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(taskStates(order))
        .containsExactly(
            "RESERVE_RESOURCES DONE",
            "CREATE_SUBSCRIPTION DONE",
            "COLLECT_PREPAID DONE",
            "NETWORK_ACTIVATE DONE",
            "CONFIRM_ACTIVE DONE",
            "NOTIFY DONE");
    assertThat(charging.received()).hasSize(1);
    JsonNode asked = charging.received().getFirst().body();
    assertThat(asked.get("orderItemId").asString()).isEqualTo(item(order));
    assertThat(asked.get("accountId").asString()).isEqualTo(account);
    assertThat(asked.get("subscriptionId").asString()).isEqualTo(lineOf(order).id());
    assertThat(asked.get("offeringVersionId").asString()).isEqualTo(pocket);
    assertThat(asked.properties()).hasSize(4);
  }

  @Test
  void aWalletWithTooLittleEndsTheOrderAndNothingStays() {
    charging.decides(call -> call.back() ? Fate.HEARD : Fate.TOO_POOR);

    Answer order = ordered(newLineOf(pocket, endingOn(7)));
    settle();

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(state(lineOf(order))).isEqualTo("CANCELLED");
    assertThat(numberIs(endingOn(7))).isNotEqualTo("ASSIGNED");
    assertThat(network.kinds()).isEmpty();
    assertThat(charging.paid()).isEmpty();
    assertThat(count("select count(*) from fallout_case")).isZero();
    String own = ownLogin(mira.id());
    for (Answer seen :
        List.of(
            readOrder(order),
            callWith(own, HttpMethod.GET, ORDERS + "/" + order.id(), null, null))) {
      assertThat(texts(seen, "tasks", "kind", "note"))
          .contains("COLLECT_PREPAID wallet.insufficient");
    }
  }

  @Test
  void moreDataIsPaidBeforeItIsGiven() {
    Answer line = lineOf(settled(newPrepaidLine()));

    Answer order = settled(moreDataFor(line));

    assertThat(taskStates(order))
        .containsExactly("COLLECT_PREPAID DONE", "APPLY_CHANGE DONE", "NOTIFY DONE");
    assertThat(texts(read(line), "items", "code")).contains("LK-ADD-5G");
    assertThat(charging.paid()).contains(item(order));
  }

  @Test
  void moreDataThatIsNotPaidIsNotGiven() {
    Answer line = lineOf(settled(newPrepaidLine()));
    charging.decides(call -> call.back() ? Fate.HEARD : Fate.TOO_POOR);

    Answer order = settled(moreDataFor(line));

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(texts(read(line), "items", "code")).containsExactly("LK-PRE-10");
    assertThat(state(read(line))).isEqualTo("ACTIVE");
    assertThat(charging.paid()).hasSize(1);
  }

  @Test
  void whoPaysLaterPaysNothingNow() {
    account = mira.body().at("/accounts/0/id").asString();
    String post = offer("LK-POST-9", "POSTPAID");

    settled(ordered(newLineOf(post)));

    assertThat(charging.received()).isEmpty();
  }

  @Test
  void aRefusalOfTheNetworkGivesTheMoneyBackWhenItIsRolledBack() {
    Answer order = settled(ordered(newLineOf(pocket, endingOn(99))));
    assertThat(charging.paid()).containsExactly(item(order));

    repaired(repair("ROLL_BACK"));

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(charging.paid()).isEmpty();
    assertThat(charging.received()).hasSize(2);
  }

  @Test
  void aCancelWhileTheWalletIsAskedGivesTheMoneyBack() {
    AtomicReference<Answer> order = new AtomicReference<>();
    AtomicReference<Answer> cancelled = new AtomicReference<>();
    charging.decides(
        call -> {
          if (!call.back()) {
            cancelled.set(cancel(order.get()));
          }
          return Fate.HEARD;
        });
    order.set(newPrepaidLine());

    settle();

    assertThat(cancelled.get().status()).isEqualTo(202);
    assertThat(orderState(order.get())).isEqualTo("CANCELLED");
    assertThat(charging.paid()).isEmpty();
    assertThat(network.kinds()).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(
      value = Fate.class,
      names = {"HEARD", "LOST", "TOO_POOR"})
  void anAnswerThatComesAfterTheOrderIsDoneChangesNothing(Fate late) {
    charging.decides(call -> theOthersAreFasterThan(late, () -> {}));

    Answer order = settled(newPrepaidLine());

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(taskStates(order)).hasSize(6).allMatch(task -> task.endsWith(" DONE"));
    assertThat(state(lineOf(order))).isEqualTo("ACTIVE");
    assertThat(charging.paid()).containsExactly(item(order));
    assertThat(charging.received()).hasSize(2);
  }

  @ParameterizedTest
  @EnumSource(
      value = Fate.class,
      names = {"HEARD", "LOST", "TOO_POOR"})
  void anAnswerThatComesAfterTheCancelIsDoneChangesNothing(Fate late) {
    AtomicReference<Answer> order = new AtomicReference<>();
    AtomicReference<List<String>> cancelled = new AtomicReference<>();
    charging.decides(
        call ->
            theOthersAreFasterThan(
                late,
                () -> {
                  cancel(order.get());
                  settle();
                  cancelled.set(taskStates(order.get()));
                }));
    order.set(newPrepaidLine());

    settle();

    assertThat(orderState(order.get())).isEqualTo("CANCELLED");
    assertThat(cancelled.get()).contains("COLLECT_PREPAID COMPENSATED DONE");
    assertThat(taskStates(order.get())).isEqualTo(cancelled.get());
    assertThat(charging.paid()).isEmpty();
    assertThat(network.kinds()).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(
      value = Fate.class,
      names = {"LOST", "ANSWER_LOST", "BUSY", "NOT_ARRIVED", "LOCKED_OUT"})
  void whatIsNotARefusalIsAskedAgainAfterAPause(Fate fate) {
    charging.decides(call -> charging.received().size() <= 2 ? fate : Fate.HEARD);
    Answer order = newPrepaidLine();

    aRound();
    assertThat(charging.received()).hasSize(1);
    aRound();
    assertThat(charging.received()).hasSize(1);
    secondsLater(1);
    aRound();
    assertThat(charging.received()).hasSize(2);
    secondsLater(4);
    aRound();
    assertThat(charging.received()).hasSize(2);
    secondsLater(1);
    aRound();
    assertThat(charging.received()).hasSize(3);
    settle();

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(charging.paid()).containsExactly(item(order));
    assertThat(charging.received()).hasSize(3);
  }

  private Fate theOthersAreFasterThan(Fate late, Runnable first) {
    if (charging.received().size() > 1) {
      return Fate.HEARD;
    }
    first.run();
    settle();
    return late;
  }

  private Answer settled(Answer order) {
    settle();
    return readOrder(order);
  }
}
