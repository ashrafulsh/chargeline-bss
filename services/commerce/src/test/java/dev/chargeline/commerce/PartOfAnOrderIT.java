package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Line;
import org.junit.jupiter.api.Test;

class PartOfAnOrderIT extends DrivenCase {

  private String extraLine;

  @Test
  void whenTheFirstLineIsRefusedTheExtraLinesEndWithIt() {
    Answer order = family(99, 10, 11);
    settle();
    assertThat(orderState(order)).isEqualTo("IN_PROGRESS");

    repaired(repair("ROLL_BACK"));

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(network.active()).isEmpty();
    assertThat(count("select count(*) from order_task where state in ('PENDING','READY')"))
        .isZero();
    assertThat(count("select count(*) from subscription where state = 'ACTIVE'")).isZero();
    assertThat(numberIs(endingOn(99))).isEqualTo("AVAILABLE");
    assertThat(numberIs(endingOn(10))).isEqualTo("AVAILABLE");
    assertThat(count("select count(*) from sim_card where state <> 'AVAILABLE'")).isZero();
  }

  @Test
  void whenAnExtraLineIsRefusedTheOthersWork() {
    Answer order = family(10, 99, 11);
    settle();

    assertThat(cancel(order).problem()).isEqualTo("order.past-point-of-no-return");
    repaired(repair("ROLL_BACK"));

    assertThat(orderState(order)).isEqualTo("PARTIAL");
    assertThat(texts(readOrder(order), "items", "state")).containsExactly("DONE", "FAILED", "DONE");
    assertThat(network.active())
        .extracting(Line::msisdn)
        .containsExactlyInAnyOrder(endingOn(10), endingOn(11));
    assertThat(count("select count(*) from subscription where state = 'ACTIVE'")).isEqualTo(2);
    assertThat(numberIs(endingOn(99))).isEqualTo("AVAILABLE");
  }

  @Test
  void anAddOnThatAppliesIsNotCancelled() {
    String more = offer("LK-ADD-5G", "ADDON", "LK-POST-20");
    Answer line = line();
    Answer order = ordered(change("ADD", line).put("offeringVersionId", more));
    settle();

    Answer refused = cancel(order);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.past-point-of-no-return");
    assertThat(texts(read(line), "items", "code"))
        .containsExactlyInAnyOrder("LK-POST-20", "LK-ADD-5G");
  }

  private Answer family(int first, int second, int third) {
    extraLine = offer("LK-LINE-10", "POSTPAID", "LK-POST-35");
    return ordered(
        newLineOf(field35, endingOn(first)),
        newLineOf(extraLine, endingOn(second)),
        newLineOf(extraLine, endingOn(third)));
  }
}
