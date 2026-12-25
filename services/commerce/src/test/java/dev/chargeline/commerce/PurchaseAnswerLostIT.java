package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestCharging.Fate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class PurchaseAnswerLostIT extends PrepaidCase {

  private static final long[] PAUSES = {1, 5, 30, 120, 600};

  private Answer order;

  @BeforeEach
  void sixAnswersAreLost() {
    charging.decides(call -> Fate.ANSWER_LOST);
    order = newPrepaidLine();
    sixTries();
  }

  @Test
  void afterSixTriesAPersonLooksAtIt() {
    assertThat(charging.received()).hasSize(6);
    assertThat(texts(theCase(), "tries", "answer")).hasSize(6).containsOnly("SILENT");
    assertThat(theCase().body().at("/case/code").asString()).isEqualTo("TECH-EXHAUSTED");
    assertThat(theCase().body().get("repairs").valueStream().map(repair -> repair.asString()))
        .containsExactlyInAnyOrder("RETRY", "ROLL_BACK");
    assertThat(orderState(order)).isEqualTo("IN_PROGRESS");
    assertThat(network.kinds()).isEmpty();
  }

  @Test
  void tryingAgainTakesTheMoneyOnce() {
    charging.hearsEverything();

    repaired(repair("RETRY"));

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(charging.paid()).containsExactly(item(order));
  }

  @Test
  void aRollBackGivesBackWhatNobodyHeardOf() {
    assertThat(charging.paid()).containsExactly(item(order));
    charging.hearsEverything();

    repaired(repair("ROLL_BACK"));

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(charging.paid()).isEmpty();
  }

  @Test
  void aCancelIsNotOverBeforeTheMoneyIsBack() {
    charging.decides(call -> Fate.LOST);
    assertThat(cancel(order).status()).isEqualTo(202);

    sixTries();

    assertThat(orderState(order)).isEqualTo("PENDING_CANCELLATION");
    assertThat(charging.paid()).containsExactly(item(order));
    assertThat(charging.received()).hasSize(12);
    assertThat(theCase().body().at("/case/compensation").asBoolean()).isTrue();
    assertThat(theCase().body().get("repairs").toString()).isEqualTo("[\"RETRY\"]");
    assertThat(readOrder(order).body().toString()).contains("Charging answered with status 504.");
    assertThat(
            callWith(ownLogin(mira.id()), HttpMethod.GET, ORDERS + "/" + order.id(), null, null)
                .body()
                .toString())
        .doesNotContain("Charging answered with status 504.");
    charging.hearsEverything();
    repaired(repair("RETRY"));
    assertThat(orderState(order)).isEqualTo("CANCELLED");
    assertThat(charging.paid()).isEmpty();
  }

  private void sixTries() {
    aRound();
    for (long pause : PAUSES) {
      secondsLater(pause);
      aRound();
    }
    secondsLater(3600);
    aRound();
  }

  private Answer theCase() {
    return agent(HttpMethod.GET, CASES + "/" + openCase(), null, null);
  }
}
