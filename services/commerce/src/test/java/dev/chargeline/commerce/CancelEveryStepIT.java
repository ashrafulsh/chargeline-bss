package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.node.ObjectNode;

@Tag("long")
class CancelEveryStepIT extends PrepaidCase {

  enum Row {
    NEW_LINE,
    PREPAID_LINE,
    PREPAID_ADD_ON,
    BROADBAND,
    PLAN,
    SAME_PROFILE,
    ADD_ON,
    TERMINATION
  }

  private static final Set<Fate> LOSSES = Set.of(Fate.LOST, Fate.ANSWER_LOST);
  private static final int MOST_STEPS = 6;
  private static final Instant MORNING = Instant.parse("2027-01-10T09:00:00Z");

  @ParameterizedTest
  @EnumSource(Row.class)
  void afterEveryTaskAnOrderIsCancelledWholeOrNotAtAll(Row row) {
    if (row != Row.PREPAID_LINE && row != Row.PREPAID_ADD_ON) {
      account = mira.body().at("/accounts/0/id").asString();
    }
    Supplier<ObjectNode> wish = wishOf(row);
    List<String> ends = new ArrayList<>();
    int orders = 0;
    for (Fate fate : new Fate[] {Fate.HEARD, Fate.LOST, Fate.ANSWER_LOST}) {
      for (int steps = 0; steps <= MOST_STEPS; steps++) {
        itIs(MORNING.plusSeconds(++orders).toString());
        String before = picture();
        Answer order = ordered(wish.get());
        network.decides(command -> fate);
        charging.decides(call -> TestCharging.Fate.valueOf(fate.name()));
        for (int step = 0; step < steps; step++) {
          asOperatorOneStep(order);
        }
        boolean isUnheard =
            LOSSES.contains(fate)
                && taskStates(order).stream().anyMatch(task -> task.contains(" RUNNING"));

        Answer answer = cancel(order);
        network.isLikeTheSandbox();
        charging.hearsEverything();
        settle();

        String what = row + " after " + steps + " steps, " + fate;
        if (answer.status() == 409) {
          assertThat(answer.problem()).as(what).isEqualTo("order.past-point-of-no-return");
          assertThat(orderState(order)).as(what).isEqualTo("COMPLETED");
          ends.add(what);
          break;
        }
        assertThat(answer.status()).as(what).isEqualTo(answerFor(answer));
        assertThat(orderState(order)).as(what).isEqualTo("CANCELLED");
        assertThat(picture()).as(what + (isUnheard ? ", unheard" : "")).isEqualTo(before);
        assertThat(count("select count(*) from fallout_case")).as(what).isZero();
      }
      if (row == Row.TERMINATION || row == Row.ADD_ON) {
        break;
      }
    }
    assertThat(ends).as(row.name()).isNotEmpty();
  }

  private static int answerFor(Answer answer) {
    return state(answer).equals("CANCELLED") ? 200 : 202;
  }

  private void asOperatorOneStep(Answer order) {
    if (count(
            "select count(*) from order_task where order_id = ?::uuid and state = 'RUNNING'",
            order.id())
        > 0) {
      driveAll();
    } else {
      work();
    }
  }

  private Supplier<ObjectNode> wishOf(Row row) {
    return switch (row) {
      case NEW_LINE -> () -> newLineOf(field20);
      case PREPAID_LINE -> () -> newLineOf(pocket);
      case PREPAID_ADD_ON -> {
        Answer line = line(account, pocket);
        yield () -> change("ADD", line).put("offeringVersionId", extra);
      }
      case BROADBAND -> {
        String fibre = offer("LK-FIB-250", "BROADBAND");
        AtomicInteger house = new AtomicInteger();
        yield () ->
            wish("ADD")
                .put("offeringVersionId", fibre)
                .put("accessRef", "FTTH-" + house.incrementAndGet());
      }
      case PLAN -> {
        Answer line = line();
        yield () ->
            planChange(line, codeOf(line).equals("LK-POST-20") ? field35 : field20)
                .put("when", "NOW");
      }
      case SAME_PROFILE -> {
        String other = offer("LK-POST-21", "POSTPAID");
        Answer line = line();
        yield () -> planChange(line, codeOf(line).equals("LK-POST-20") ? other : field20);
      }
      case ADD_ON -> {
        String more = offer("LK-ADD-2G", "ADDON", "LK-POST-20");
        Answer line = line();
        yield () -> change("ADD", line).put("offeringVersionId", more);
      }
      case TERMINATION -> {
        Answer line = line();
        yield () -> change("DELETE", line);
      }
    };
  }

  private String codeOf(Answer line) {
    return read(line)
        .body()
        .get("items")
        .valueStream()
        .filter(item -> !item.has("to"))
        .findFirst()
        .orElseThrow()
        .get("code")
        .asString();
  }

  private String picture() {
    return String.join(
            "\n",
            rows(
                """
                select state || ' ' || coalesce(terminate_at::text, '-') || ' '
                       || (select string_agg(offering_version_id || ' ' || coalesce(to_at::text, '-'),
                                             ',' order by id)
                             from subscription_item i where i.subscription_id = s.id)
                  from subscription s where state <> 'CANCELLED' order by id
                """))
        + rows("select number from msisdn where state = 'ASSIGNED' order by number")
        + rows("select iccid from sim_card where state = 'ASSIGNED' order by iccid")
        + rows("select subscription_id::text from open_line_order")
        + charging.paid()
        + network.active().stream()
            .map(line -> line.lineRef() + " " + line.profile() + " " + line.barred())
            .toList();
  }

  @Test
  void aCompletedOrderIsNotCancelled() {
    account = mira.body().at("/accounts/0/id").asString();
    Answer order = ordered(newLineOf(field20));
    settle();

    assertThat(cancel(order).problem()).isEqualTo("order.past-point-of-no-return");
    Answer draft = previewed(newLineOf(field20));
    assertThat(cancel(draft).problem()).isEqualTo("order.not-open");
  }
}
