package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Line;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("long")
class CancelRaceIT extends DrivenCase {

  @Test
  void aCancelAndAnActivationNeverMix() throws InterruptedException {
    importing(NUMBERS, numbers(110));
    importing(SIMS, cards(120));
    int cancelled = 0;
    for (int round = 0; round < 100; round++) {
      Answer order = ordered(add(field20, numberId(round), freeCard()));
      if (round % 2 == 0) {
        work();
      }
      int here = round;
      List<Object> answers =
          together(
              List.<Callable<Object>>of(
                  () -> {
                    Thread.sleep(here % 25 * 5L);
                    return cancel(order);
                  },
                  () -> {
                    work();
                    driveAll();
                    work();
                    return "";
                  }));
      settle();

      Answer line = lineOrNothing(order);
      int status = ((Answer) answers.getFirst()).status();
      if (status == 409) {
        assertThat(orderState(order)).isEqualTo("COMPLETED");
        assertThat(state(line)).isEqualTo("ACTIVE");
        assertThat(network.active())
            .extracting(Line::lineRef)
            .containsExactly(UUID.fromString(line.id()));
        act(line, "terminate", "{}");
      } else {
        cancelled++;
        assertThat(status).isIn(200, 202);
        assertThat(orderState(order)).isEqualTo("CANCELLED");
        assertThat(line == null ? "CANCELLED" : state(line)).isEqualTo("CANCELLED");
      }
      assertThat(network.active()).isEmpty();
      assertThat(count("select count(*) from msisdn where state = 'ASSIGNED'")).isZero();
      assertThat(count("select count(*) from fallout_case")).isZero();
    }
    assertThat(cancelled).isBetween(1, 99);
  }

  private String numberId(int round) {
    String number = endingOn(round < 90 ? round : round + 10);
    return reserve("{\"number\":\"" + number + "\"}").body().at("/numbers/0/id").asString();
  }

  private Answer lineOrNothing(Answer order) {
    return count(
                "select count(*) from product_order_item"
                    + " where order_id = ?::uuid and subscription_id is not null",
                order.id())
            == 0
        ? null
        : lineOf(order);
  }
}
