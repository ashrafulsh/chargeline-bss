package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.commerce.application.LineKeeper;
import dev.chargeline.sandbox.domain.Command.Kind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class WaitingOrderIT extends DrivenCase {

  @Autowired private LineKeeper keeper;

  @Test
  void aChangeOnItsDayAndAnAddOnBeforeItBothEndRight() {
    String more = offer("LK-ADD-5G", "ADDON", "LK-POST-35");
    Answer line = line(account, field35);
    Answer smaller = ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));
    Answer addOn = ordered(change("ADD", line).put("offeringVersionId", more));
    settle();
    assertThat(orderState(addOn)).isEqualTo("COMPLETED");
    assertThat(orderState(smaller)).isEqualTo("ACKNOWLEDGED");

    keeper.work();
    settle();
    assertThat(network.line(line.id()).orElseThrow().profile()).isEqualTo("MB-100");
    itIs("2027-01-31T23:00:00Z");
    keeper.work();
    settle();

    assertThat(orderState(smaller)).isEqualTo("COMPLETED");
    assertThat(network.line(line.id()).orElseThrow().profile()).isEqualTo("MB-50");
    assertThat(texts(read(line), "items", "role", "code", "from", "to"))
        .contains(
            "MAIN LK-POST-20 2027-01-31T23:00:00Z -",
            "ADDON LK-ADD-5G 2027-01-10T09:00:00Z 2027-01-31T23:00:00Z");
  }

  @Test
  void aTerminationBesideAWaitingChangeMustReplaceIt() {
    Answer line = line(account, field35);
    Answer waiting = ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));
    Answer end = previewed(change("DELETE", line).put("on", "2027-01-20"));
    assertThat(submit(end).problem()).isEqualTo("order.line-waiting");

    Answer replaced = order(HttpMethod.POST, end, "/submit?replacesOrderId=" + waiting.id(), null);

    assertThat(replaced.status()).as(String.valueOf(replaced.body())).isEqualTo(202);
    assertThat(orderState(waiting)).isEqualTo("CANCELLED");
    itIs("2027-01-20T23:00:00Z");
    keeper.work();
    settle();
    assertThat(state(read(line))).isEqualTo("TERMINATED");
  }

  @Test
  void aChangeWhoseLineIsBusyStartsAMinuteLater() {
    Answer line = line(account, field35);
    Answer smaller = ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));
    itIs("2027-01-31T22:59:30Z");
    lineIsTakenByAnother(line);
    itIs("2027-01-31T23:00:00Z");
    keeper.work();
    settle();
    assertThat(orderState(smaller)).isEqualTo("ACKNOWLEDGED");
    assertThat(count("select count(*) from fallout_case")).isZero();

    owner()
        .update("delete from open_line_order where mode = 'RUNNING' and tenant_id = ?", operator);
    itIs("2027-01-31T23:01:00Z");
    keeper.work();
    settle();

    assertThat(orderState(smaller)).isEqualTo("COMPLETED");
    assertThat(texts(read(line), "items", "role", "code", "from"))
        .contains("MAIN LK-POST-20 2027-01-31T23:00:00Z");
  }

  @Test
  void afterAnHourAPersonIsAsked() {
    Answer line = line(account, field35);
    Answer smaller = ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));
    lineIsTakenByAnother(line);
    itIs("2027-01-31T23:59:59Z");
    keeper.work();
    assertThat(count("select count(*) from fallout_case")).isZero();
    itIs("2027-02-01T00:00:00Z");
    keeper.work();
    keeper.work();
    assertThat(rows("select code || ' ' || state from fallout_case"))
        .containsExactly("LINE-BUSY OPEN");
    assertThat(repair(openCase(), repair("ROLL_BACK")).status()).isEqualTo(409);

    owner()
        .update("delete from open_line_order where mode = 'RUNNING' and tenant_id = ?", operator);
    repaired(repair("RETRY"));
    keeper.work();
    settle();

    assertThat(orderState(smaller)).isEqualTo("COMPLETED");
  }

  @Test
  void aCancelledChangeNeverComes() {
    Answer line = line(account, field35);
    Answer smaller = ordered(planChange(line, field20).put("when", "NEXT_CYCLE"));

    Answer cancelled = cancel(smaller);
    assertThat(cancelled.status()).isEqualTo(200);
    assertThat(state(cancelled)).isEqualTo("CANCELLED");
    itIs("2027-02-02T09:00:00Z");
    keeper.work();
    settle();

    assertThat(network.received()).noneMatch(command -> command.kind() == Kind.MODIFY);
    assertThat(texts(read(line), "items", "code", "to")).containsExactly("LK-POST-35 -");
    network.decides(command -> Fate.HEARD);
    assertThat(state(act(read(line), "terminate", "{}"))).isEqualTo("TERMINATED");
  }

  private void lineIsTakenByAnother(Answer line) {
    Answer other = draft(account);
    owner()
        .update(
            "update product_order set state = 'ACKNOWLEDGED', number = 'LK-O99999',"
                + " submitted_at = changed_at where id = cast(? as uuid)",
            other.id());
    owner()
        .update(
            "insert into open_line_order (tenant_id, subscription_id, mode, order_id)"
                + " values (?, cast(? as uuid), 'RUNNING', cast(? as uuid))",
            operator,
            line.id(),
            other.id());
  }
}
