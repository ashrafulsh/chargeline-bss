package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class EndIsForStaffIT extends DrivenCase {

  @Test
  void aCustomerEndsNoLineByAnOrder() {
    Answer line = line();
    String own = ownLogin(mira.id());
    Answer draft =
        callWith(
            own, HttpMethod.POST, ORDERS, null, JSON.createObjectNode().put("accountId", account));
    String path = ORDERS + "/" + draft.id();

    Answer refused =
        callWith(own, HttpMethod.PUT, path + "/items", draft.tag(), body(change("DELETE", line)));
    assertThat(refused.status()).isEqualTo(403);
    assertThat(refused.problem()).isEqualTo("order.staff-only");

    Answer byStaff = previewed(change("DELETE", line));
    refused =
        callWith(
            own, HttpMethod.POST, ORDERS + "/" + byStaff.id() + "/submit", byStaff.tag(), null);
    assertThat(refused.status()).isEqualTo(403);
    assertThat(state(read(line))).isEqualTo("ACTIVE");
  }

  @Test
  void aCustomerTakesNoEndBackThatStaffHasOrdered() {
    Answer line = line(account, field35);
    Answer end = ordered(change("DELETE", line).put("on", "2027-01-20"));
    String own = ownLogin(mira.id());
    String path = ORDERS + "/" + end.id();

    assertThat(
            callWith(own, HttpMethod.GET, path, null, null).body().get("cancellable").asBoolean())
        .isFalse();
    assertThat(callWith(own, HttpMethod.POST, path + "/cancel", null, null).status())
        .isEqualTo(403);
    Answer smaller = previewed(planChange(line, field20).put("when", "NEXT_CYCLE"));
    assertThat(
            callWith(
                    own,
                    HttpMethod.POST,
                    ORDERS + "/" + smaller.id() + "/submit?replacesOrderId=" + end.id(),
                    smaller.tag(),
                    null)
                .status())
        .isEqualTo(403);
    assertThat(state(read(line))).isEqualTo("PENDING_TERMINATE");
  }

  @Test
  void theHistoryNamesWhoTookTheEndBack() {
    Answer line = line();
    Answer end = ordered(change("DELETE", line).put("on", "2027-01-20"));

    Answer kept =
        callWith(otherAgent(), HttpMethod.POST, ORDERS + "/" + end.id() + "/cancel", null, null);

    assertThat(kept.status()).isEqualTo(200);
    assertThat(texts(read(line), "history", "action", "actor").getFirst())
        .isEqualTo("WITHDRAW other.person");
  }
}
