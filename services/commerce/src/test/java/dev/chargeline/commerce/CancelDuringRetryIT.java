package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.commerce.application.FalloutCases.Wish;
import dev.chargeline.commerce.application.OrderRefused;
import dev.chargeline.commerce.application.OrderView;
import dev.chargeline.commerce.application.Orders;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Command.Kind;
import dev.chargeline.sandbox.domain.Line;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("long")
class CancelDuringRetryIT extends DrivenCase {

  private static final int RUNS = Integer.getInteger("chargeline.cancel-runs", 2000);
  private static final int LINES_OF_AN_ACCOUNT = 50;
  private static final long SEED = 20270111L;
  private static final Fate[] FATES = {
    Fate.HEARD, Fate.HEARD, Fate.LOST, Fate.ANSWER_LOST, Fate.HELD
  };

  @Autowired private Orders orders;

  @Test
  void theRetryOfACancelledActivationSendsNothing() {
    network.decides(command -> command.kind() == Kind.ACTIVATE ? Fate.LOST : Fate.HEARD);
    Answer order = ordered(newLineOf(field20));
    work();
    Job waiting = jobs().getFirst();
    assertThat(drive(waiting)).isFalse();
    cancel(order);
    driveAll();
    assertThat(orderState(order)).isEqualTo("CANCELLED");

    assertThat(drive(waiting)).isTrue();

    assertThat(network.kinds()).containsExactly("ACTIVATE", "DEACTIVATE");
    nothingIsLeft();
  }

  @Test
  void theRetryComesBeforeTheCompensation() {
    network.decides(command -> command.kind() == Kind.ACTIVATE ? Fate.LOST : Fate.HEARD);
    Answer order = ordered(newLineOf(field20));
    work();
    Job waiting = jobs().getFirst();
    drive(waiting);
    cancel(order);

    assertThat(drive(waiting)).isTrue();
    assertThat(network.kinds()).containsExactly("ACTIVATE");
    driveAll();

    assertThat(network.kinds()).containsExactly("ACTIVATE", "DEACTIVATE");
    assertThat(orderState(order)).isEqualTo("CANCELLED");
    nothingIsLeft();
  }

  @Test
  void aCancelledPlanChangeKeepsTheProfile() {
    Answer line = line();
    network.decides(command -> Fate.LOST);
    Answer order = ordered(planChange(line, field35));
    work();
    Job waiting = jobs().getFirst();
    drive(waiting);
    network.isLikeTheSandbox();
    cancel(order);
    driveAll();
    drive(waiting);

    assertThat(orderState(order)).isEqualTo("CANCELLED");
    assertThat(network.line(line.id()).orElseThrow().profile()).isEqualTo("MB-50");
    assertThat(network.kinds()).containsExactly("ACTIVATE", "MODIFY", "MODIFY");
  }

  @Test
  void aRollBackOfOneItemStopsItsRetry() {
    network.decides(command -> Fate.LOST);
    Answer order = ordered(newLineOf(field20));
    work();
    Job waiting = jobs().getFirst();
    settle();
    network.isLikeTheSandbox();

    repaired(repair("ROLL_BACK"));
    assertThat(drive(waiting)).isTrue();

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(network.kinds().getLast()).isEqualTo("DEACTIVATE");
    nothingIsLeft();
  }

  @Test
  @Timeout(value = 15, unit = TimeUnit.MINUTES)
  void whateverIsLostNetworkAndCommerceAgree() {
    importing(NUMBERS, numbers(RUNS + 100));
    importing(SIMS, cards(RUNS + 100));
    List<UUID> numbers = ids("msisdn", "number");
    List<UUID> cards = ids("sim_card", "iccid");
    int cancelled = 0;
    for (int run = 0; run < RUNS; run++) {
      long seed = SEED + run;
      if (run % LINES_OF_AN_ACCOUNT == 0) {
        account = open(mira.id(), prepaid().put("kind", "POSTPAID")).id();
      }
      cancelled += one(new Random(seed), numbers.get(run), cards.get(run), "seed " + seed) ? 1 : 0;
    }
    assertThat(cancelled).isBetween(RUNS / 10, RUNS * 9 / 10);
  }

  private boolean one(Random chance, UUID number, UUID card, String what) {
    network.decides(command -> FATES[chance.nextInt(FATES.length)]);
    UUID order =
        submitted(
            new OrderItem(
                UUID.randomUUID(),
                OrderAction.ADD,
                UUID.fromString(field20),
                null,
                new Parts(number, card, null),
                Start.NOW,
                null));
    int moments = 1 + chance.nextInt(8);
    int cancelAt = chance.nextInt(moments + 3);
    for (int moment = 0; moment < moments; moment++) {
      if (moment == cancelAt) {
        cancelled(order);
      }
      switch (chance.nextInt(4)) {
        case 0 -> work();
        case 1 -> network.release();
        default -> {
          work();
          driveAll();
        }
      }
    }
    network.isLikeTheSandbox();
    settle();
    if (chance.nextBoolean()) {
      network.release();
    }
    solveWhatIsStuck(chance);
    settle();
    network.release();

    String end = rows("select state from product_order where id = '" + order + "'").getFirst();
    String line =
        rows("select coalesce(max(s.id::text), '') from product_order_item i"
                + " join subscription s on s.id = i.subscription_id"
                + " where i.order_id = '"
                + order
                + "'")
            .getFirst();
    String place = rows("select state from msisdn where id = '" + number + "'").getFirst();
    String sim = rows("select state from sim_card where id = '" + card + "'").getFirst();
    if (end.equals("COMPLETED")) {
      assertThat(network.line(line).orElseThrow())
          .as(what)
          .extracting(Line::state, Line::profile, Line::barred)
          .containsExactly(Line.State.ACTIVE, "MB-50", Barred.NONE);
      assertThat(place + " " + sim).as(what).isEqualTo("ASSIGNED ASSIGNED");
      return false;
    }
    assertThat(end).as(what).isIn("CANCELLED", "FAILED");
    if (!line.isEmpty()) {
      assertThat(network.known(line)).as(what).isEmpty();
      assertThat(rows("select state from subscription where id = '" + line + "'"))
          .as(what)
          .containsExactly("CANCELLED");
    }
    assertThat(place + " " + sim).as(what).isEqualTo("AVAILABLE AVAILABLE");
    return true;
  }

  private UUID submitted(OrderItem wish) {
    return asOperator(
        () -> {
          OrderView draft = orders.create(UUID.fromString(account), AGENT);
          OrderView filled =
              orders.items(draft.order().id(), draft.order().version(), List.of(wish), AGENT);
          OrderView priced = orders.preview(filled.order().id(), AGENT);
          try {
            return orders
                .submit(priced.order().id(), priced.order().version(), null, AGENT)
                .order()
                .id();
          } catch (OrderRefused refused) {
            throw new AssertionError(String.valueOf(refused.faults()), refused);
          }
        });
  }

  private void cancelled(UUID order) {
    asOperator(
        () -> {
          try {
            return orders.cancel(order, "Changed their mind.", AGENT);
          } catch (OrderRefused refused) {
            assertThat(refused.reason()).isEqualTo(OrderRefused.Reason.PAST_THE_RETURN);
            return null;
          }
        });
  }

  private void solveWhatIsStuck(Random chance) {
    for (String id : rows("select id::text from fallout_case where state <> 'RESOLVED'")) {
      Repair repair = chance.nextBoolean() ? Repair.RETRY : Repair.ROLL_BACK;
      asOperator(
          () -> {
            Wish wish = new Wish(repair, "Seen by a test.", null, null, null);
            try {
              return cases.repair(UUID.fromString(id), wish, AGENT);
            } catch (OrderRefused refused) {
              Repair other = repair == Repair.RETRY ? Repair.ROLL_BACK : Repair.RETRY;
              return cases.repair(
                  UUID.fromString(id), new Wish(other, "Again.", null, null, null), AGENT);
            }
          });
    }
  }

  private List<UUID> ids(String table, String by) {
    return inside(
        () -> database.sql("select id from " + table + " order by " + by).query(UUID.class).list());
  }

  private void nothingIsLeft() {
    assertThat(network.active()).isEmpty();
    assertThat(count("select count(*) from msisdn where state = 'ASSIGNED'")).isZero();
    assertThat(count("select count(*) from sim_card where state <> 'AVAILABLE'")).isZero();
    assertThat(count("select count(*) from subscription where state <> 'CANCELLED'")).isZero();
  }
}
