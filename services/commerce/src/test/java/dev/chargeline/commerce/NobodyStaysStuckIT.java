package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.commerce.application.LineKeeper;
import dev.chargeline.commerce.application.Network;
import dev.chargeline.sandbox.domain.Command.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class NobodyStaysStuckIT extends DrivenCase {

  @MockitoSpyBean private Network spied;
  @Autowired private LineKeeper keeper;

  @Test
  void aCancelLeavesTheCaseOfACompensationOpen() {
    network.decides(command -> Fate.LOST);
    Answer order = ordered(newLineOf(field20));
    settle();
    repaired(repair("ROLL_BACK"));
    String undo = openCase();

    assertThat(cancel(order).status()).isEqualTo(202);
    settle();
    assertThat(orderState(order)).isEqualTo("PENDING_CANCELLATION");
    assertThat(openCase()).isEqualTo(undo);

    network.isLikeTheSandbox();
    repaired(repair("RETRY"));
    assertThat(orderState(order)).isEqualTo("CANCELLED");
    assertThat(network.active()).isEmpty();
    assertThat(count("select count(*) from sim_card where state <> 'AVAILABLE'")).isZero();
  }

  @Test
  void aLineIsPaidForFromTheDayItWorkedNotFromTheRepair() {
    network.decides(command -> Fate.ANSWER_LOST);
    Answer order = ordered(newLineOf(field20));
    work();
    itIs("2027-01-10T09:00:05Z");
    driveAll();
    network.isSilent(true);
    settle();
    itIs("2027-01-10T12:00:00Z");
    network.isSilent(false);

    repaired(repair("RETRY"));

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(lineOf(order).body().get("activatedAt").asString())
        .isEqualTo("2027-01-10T09:00:05Z");
  }

  @Test
  void anOrderWhoseLineCannotBeMadeIsRolledBack() {
    ObjectNode wish = newLineOf(field20);
    Answer order = ordered(wish);
    owner()
        .execute(
            "alter table subscription add constraint nobody_new"
                + " check (state <> 'PENDING_ACTIVE') not valid");
    try {
      for (int minute = 1; minute <= 6; minute++) {
        work();
        itIs("2027-01-10T09:0" + minute + ":00Z");
      }
      assertThat(rows("select code from fallout_case")).containsExactly("TECH-EXHAUSTED");

      repaired(repair("ROLL_BACK"));
    } finally {
      owner().execute("alter table subscription drop constraint nobody_new");
    }

    assertThat(orderState(order)).isEqualTo("FAILED");
    assertThat(count("select count(*) from sim_card where state <> 'AVAILABLE'")).isZero();
    assertThat(network.received()).isEmpty();
  }

  @Test
  void oneBusyAccountDoesNotStopTheOthers() {
    network.isSilent(true);
    ordered(newLineOf(field20));
    String first = account;
    account = open(mira.id(), prepaid().put("kind", "POSTPAID")).id();
    ordered(newLineOf(field20));
    settle();
    List<String> stuck =
        rows(
            "select f.id::text from fallout_case f join product_order r on r.id = f.order_id"
                + " order by r.billing_account_id = '"
                + first
                + "' desc");
    ObjectNode ids = JSON.createObjectNode();
    ids.set("ids", JSON.valueToTree(stuck));

    Answer done =
        inside(
            () -> {
              database
                  .sql("select id from billing_account where id = ?::uuid for update")
                  .param(account)
                  .query(String.class)
                  .single();
              return call("order-operator", HttpMethod.POST, CASES + "/bulk-retry", null, ids);
            });

    assertThat(done.status()).as(String.valueOf(done.body())).isEqualTo(200);
    assertThat(done.body().get("again").asInt()).isEqualTo(1);
    assertThat(names(done.body().get("left"))).containsExactly(stuck.getLast());
  }

  @Test
  void aFaultOfOursBecomesACaseToo() {
    doThrow(new IllegalStateException("A fault of ours.")).when(spied).send(any());
    Answer order = ordered(newLineOf(field20));
    work();
    for (int round = 0; round < 6; round++) {
      try {
        driveAll();
      } catch (IllegalStateException expected) {
        assertThat(expected).hasMessage("A fault of ours.");
      }
    }
    assertThat(rows("select code from fallout_case")).containsExactly("TECH-EXHAUSTED");

    reset(spied);
    repaired(repair("RETRY"));
    assertThat(orderState(order)).isEqualTo("COMPLETED");
  }

  @Test
  void anAccessThatIsTakenHasNoOtherNumber() {
    String fibre = offer("LK-FIB-250", "BROADBAND");
    network.decides(command -> command.kind() == Kind.ACTIVATE ? Fate.NUMBER_TAKEN : Fate.HEARD);
    Answer order = ordered(wish("ADD").put("offeringVersionId", fibre).put("accessRef", "FTTH-7"));
    settle();
    String id = openCase();
    String free = rows("select id::text from msisdn where state = 'AVAILABLE' limit 1").getFirst();

    Answer one = call("order-operator", HttpMethod.GET, CASES + "/" + id, null, null);
    assertThat(one.body().get("repairs").toString()).isEqualTo("[\"ROLL_BACK\"]");
    assertThat(repair(id, repair("CHANGE_NUMBER").put("msisdnId", free)).problem())
        .isEqualTo("fallout.repair-not-allowed");

    repaired(repair("ROLL_BACK"));
    assertThat(orderState(order)).isEqualTo("FAILED");
  }

  @Test
  void aRetryOnALineThatIsStillBusyIsSeenAgainAtOnce() {
    Answer line = line(account, field35);
    ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));
    Answer other = ordered(change("ADD", line).put("offeringVersionId", addOn()));
    network.isLikeTheSandbox();
    owner()
        .update(
            "update order_task set not_before = '2028-01-01' where state = 'READY'"
                + " and order_id = cast(? as uuid)",
            other.id());
    itIs("2027-02-01T00:00:00Z");
    keeper.work();
    String first = openCase();

    assertThat(repair(first, repair("RETRY")).status()).isEqualTo(200);
    keeper.work();

    assertThat(openCase()).isNotEqualTo(first);
  }

  private String addOn() {
    return offer("LK-ADD-5G", "ADDON", "LK-POST-35");
  }

  private static List<String> names(JsonNode list) {
    return list.valueStream().map(one -> one.asString()).toList();
  }
}
