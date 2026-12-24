package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WaitingOrderRulesIT extends OrderTest {

  @Test
  void aSecondChangeWaitsInVainWhileAnAddOnMayCome() {
    String fiveGigabytes = offer("LK-ADD-5G", "ADDON", "LK-POST-20");
    Answer line = line();
    Answer waiting = ordered(planChange(line, field35).put("when", "NEXT_CYCLE"));
    assertThat(count("select count(*) from open_line_order where mode = 'WAITING'")).isEqualTo(1);

    Answer refused = submit(previewed(change("DELETE", line).put("on", "2027-01-20")));

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.line-waiting");
    assertThat(refused.body().get("orderId").asString()).isEqualTo(waiting.id());
    assertThat(submit(previewed(planChange(line, field35))).problem())
        .isEqualTo("order.line-waiting");
    Answer addOn = ordered(change("ADD", line).put("offeringVersionId", fiveGigabytes));
    assertThat(plan(addOn)).containsExactly("APPLY_CHANGE READY", "NOTIFY PENDING 0");
    assertThat(
            submit(previewed(change("ADD", line).put("offeringVersionId", fiveGigabytes)))
                .problem())
        .isEqualTo("order.line-busy");
  }

  @Test
  void anExtraLineCannotCountOnAnOfferThatIsAboutToGo() {
    String extraLine = offer("LK-LINE-10", "POSTPAID", "LK-POST-20");
    Answer line = line();
    ordered(planChange(line, field35).put("when", "NEXT_CYCLE"));

    assertThat(submit(previewed(newLineOf(extraLine))).faults())
        .containsExactly("offer.dependency /items/0/offeringVersionId");
  }
}
