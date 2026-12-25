package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.OrderTask.State.COMPENSATED;
import static dev.chargeline.commerce.domain.OrderTask.State.DONE;
import static dev.chargeline.commerce.domain.OrderTask.State.FAILED;
import static dev.chargeline.commerce.domain.OrderTask.State.READY;
import static dev.chargeline.commerce.domain.OrderTask.State.RUNNING;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.Decomposition.Part;
import dev.chargeline.commerce.domain.Fulfilment.Ends;
import dev.chargeline.commerce.domain.OrderTask.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class FulfilmentTest {

  private static final UUID MAIN = new UUID(1, 1);
  private static final UUID EXTRA = new UUID(1, 2);
  private static final UUID THIRD = new UUID(1, 3);
  private static final Part FIELD =
      new Part(MAIN, OrderAction.ADD, OfferKind.POSTPAID, false, false, null);

  private long next;

  @Test
  void aTaskIsReadyWhenEverythingBeforeItIsDone() {
    List<OrderTask> plan = plan(FIELD, waiting(EXTRA));
    assertThat(names(Fulfilment.ready(plan))).isEmpty();
    plan = with(plan, Map.of(0, DONE, 5, DONE));
    assertThat(names(Fulfilment.ready(plan))).containsExactly("1 CREATE_SUBSCRIPTION");
    plan = with(plan, Map.of(1, DONE, 2, DONE, 3, DONE));
    assertThat(names(Fulfilment.ready(plan))).containsExactly("1 NOTIFY", "2 CREATE_SUBSCRIPTION");
  }

  @ParameterizedTest
  @EnumSource(
      value = State.class,
      names = {"FAILED", "SKIPPED", "COMPENSATED", "RUNNING"})
  void nothingFollowsATaskThatIsNotDone(State state) {
    assertThat(Fulfilment.ready(with(plan(FIELD), Map.of(0, state)))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "1,0,0,IN_PROGRESS",
    "1,2,1,IN_PROGRESS",
    "0,3,0,COMPLETED",
    "0,2,1,PARTIAL",
    "0,0,3,FAILED"
  })
  void theOrderEndsAsItsItemsDo(int open, int done, int failed, OrderState wanted) {
    assertThat(new Ends(open, done, failed).state()).isEqualTo(wanted);
  }

  @Test
  void aRollBackCoversTheItemAndEverythingThatWaitsForIt() {
    List<OrderTask> plan =
        plan(
            FIELD,
            waiting(EXTRA),
            new Part(THIRD, OrderAction.ADD, OfferKind.POSTPAID, false, false, EXTRA));
    assertThat(Fulfilment.covered(MAIN, plan)).containsExactlyInAnyOrder(MAIN, EXTRA, THIRD);
    assertThat(Fulfilment.covered(EXTRA, plan)).containsExactlyInAnyOrder(EXTRA, THIRD);
    assertThat(Fulfilment.covered(THIRD, plan)).containsExactly(THIRD);
  }

  @ParameterizedTest
  @CsvSource({
    "0,''",
    "1,RESERVE_RESOURCES",
    "2,CREATE_SUBSCRIPTION RESERVE_RESOURCES",
    "3,NETWORK_ACTIVATE CREATE_SUBSCRIPTION RESERVE_RESOURCES"
  })
  void everyPrefixIsUndoneInReverse(int done, String wanted) {
    List<OrderTask> plan = plan(FIELD);
    for (int place = 0; place < done; place++) {
      plan = with(plan, Map.of(place, DONE));
    }
    assertThat(undone(plan, Set.of())).isEqualTo(wanted);
  }

  @Test
  void whatHasNoSureEndIsUndoneAndARefusalIsNot() {
    List<OrderTask> begun = with(plan(FIELD), Map.of(0, DONE, 1, DONE));
    List<OrderTask> running = with(begun, Map.of(2, RUNNING));
    List<OrderTask> failed = with(begun, Map.of(2, FAILED));
    String all = "NETWORK_ACTIVATE CREATE_SUBSCRIPTION RESERVE_RESOURCES";
    assertThat(undone(running, Set.of())).isEqualTo(all);
    assertThat(undone(failed, Set.of())).isEqualTo(all);
    assertThat(undone(failed, Set.of(failed.get(2).id())))
        .isEqualTo("CREATE_SUBSCRIPTION RESERVE_RESOURCES");
    assertThat(undone(with(begun, Map.of(1, COMPENSATED, 2, COMPENSATED)), Set.of()))
        .isEqualTo("RESERVE_RESOURCES");
  }

  @Test
  void itemsThatWaitAreUndoneBeforeTheItemTheyWaitFor() {
    List<OrderTask> plan = with(plan(FIELD, waiting(EXTRA)), Map.of(0, DONE, 1, DONE, 5, DONE));
    assertThat(names(Fulfilment.toUndo(plan, Set.of())))
        .containsExactly("2 RESERVE_RESOURCES", "1 CREATE_SUBSCRIPTION", "1 RESERVE_RESOURCES");
  }

  @ParameterizedTest
  @CsvSource({"READY,''", "RUNNING,COLLECT_PREPAID", "FAILED,COLLECT_PREPAID"})
  void moneyThatMayHaveBeenTakenIsGivenBack(State state, String wanted) {
    List<OrderTask> plan =
        plan(new Part(MAIN, OrderAction.ADD, OfferKind.ADDON, false, true, null));
    assertThat(undone(with(plan, Map.of(0, state)), Set.of())).isEqualTo(wanted);
  }

  @Test
  void aPlanChangeGivesTheOldProfileBack() {
    List<OrderTask> plan =
        plan(new Part(MAIN, OrderAction.MODIFY, OfferKind.POSTPAID, true, false, null));
    assertThat(undone(with(plan, Map.of(0, RUNNING)), Set.of())).isEqualTo("NETWORK_MODIFY");
  }

  @Test
  void aLineThatWorksOrAnOfferThatRunsIsPastThePointOfNoReturn() {
    assertThat(past(FIELD, Map.of(0, DONE, 1, DONE, 2, DONE, 3, READY))).isFalse();
    assertThat(past(FIELD, Map.of(0, DONE, 1, DONE, 2, DONE, 3, DONE))).isTrue();
    Part addOn = new Part(MAIN, OrderAction.ADD, OfferKind.ADDON, false, false, null);
    assertThat(past(addOn, Map.of())).isFalse();
    assertThat(past(addOn, Map.of(0, DONE))).isTrue();
  }

  @ParameterizedTest
  @CsvSource({"PENDING,false", "READY,false", "RUNNING,true", "FAILED,true", "DONE,true"})
  void anEndIsFinalAsSoonAsTheNetworkWasAsked(State state, boolean wanted) {
    Part end = new Part(MAIN, OrderAction.DELETE, OfferKind.POSTPAID, false, false, null);
    assertThat(past(end, Map.of(0, state))).isEqualTo(wanted);
  }

  private boolean past(Part part, Map<Integer, State> states) {
    return Fulfilment.isPastTheReturn(with(plan(part), states));
  }

  private static String undone(List<OrderTask> plan, Set<UUID> refused) {
    return String.join(
        " ", Fulfilment.toUndo(plan, refused).stream().map(task -> task.kind().name()).toList());
  }

  private static Part waiting(UUID item) {
    return new Part(item, OrderAction.ADD, OfferKind.POSTPAID, false, false, MAIN);
  }

  private List<OrderTask> plan(Part... parts) {
    return Decomposition.of(List.of(parts), () -> new UUID(9, next++));
  }

  private static List<OrderTask> with(List<OrderTask> plan, Map<Integer, State> states) {
    List<OrderTask> changed = new ArrayList<>(plan);
    states.forEach((place, state) -> changed.set(place, plan.get(place).in(state)));
    return changed;
  }

  private static List<String> names(List<OrderTask> tasks) {
    return tasks.stream()
        .map(task -> task.itemId().getLeastSignificantBits() + " " + task.kind())
        .toList();
  }
}
