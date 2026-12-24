package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "chargeline.activation=")
class StateOrderIT extends OrderTest {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";
  private static final String FRAUD = "{\"reason\":\"FRAUD\"}";

  @Test
  void aSuspensionIsOneOrderWhoseFirstTaskIsDone() {
    Answer line = working();

    Answer suspended = act(line, "suspend", ASKED);

    assertThat(suspended.status()).as(String.valueOf(suspended.body())).isEqualTo(200);
    assertThat(state(suspended)).isEqualTo("SUSPENDED");
    assertThat(suspended.body().get("applying").asBoolean()).isTrue();
    assertThat(
            texts(
                agent(HttpMethod.GET, LINES + "?accountId=" + account, null, null),
                "items",
                "state",
                "applying"))
        .containsExactly("SUSPENDED true");
    Answer order = onlyOrder();
    assertThat(state(order)).isEqualTo("ACKNOWLEDGED");
    assertThat(plan(order))
        .containsExactly("APPLY_STATE DONE", "NETWORK_SET_STATE READY 0", "NOTIFY PENDING 1");
    assertThat(texts(order, "items", "action", "subscriptionId", "addReason", "removeReason"))
        .containsExactly("SET_STATE " + line.id() + " CUSTOMER -");
  }

  @Test
  void suspendAndLiftInEveryOrderOfArrival() throws InterruptedException {
    Answer line = working();
    line = act("agent-supervisor", line, "suspend", FRAUD);
    String tag = line.tag();
    Answer read = line;

    List<Integer> answers =
        together(
            List.of(
                () -> act(read, "suspend", ASKED).status(),
                () -> act("agent-supervisor", read, "resume", FRAUD).status()));
    assertThat(answers).containsExactlyInAnyOrder(200, 412);
    assertThat(read(line).tag()).isNotEqualTo(tag);

    Answer now = read(line);
    now = act(now, texts(now).contains("CUSTOMER") ? "resume" : "suspend", ASKED);
    assertThat(now.status()).isEqualTo(200);
    assertThat(count("select count(*) from product_order")).isEqualTo(3);
    assertThat(
            count("select count(*) from order_task where kind = 'APPLY_STATE' and state = 'DONE'"))
        .isEqualTo(3);
    assertThat(count("select count(*) from open_line_order")).isZero();
  }

  @Test
  void aWaitingPlanChangeIsNotInTheWay() {
    Answer line = working();
    ordered(planChange(line, field35).put("when", "NEXT_CYCLE"));

    Answer suspended = act(line, "suspend", ASKED);
    Answer back = act(suspended, "resume", ASKED);

    assertThat(state(back)).isEqualTo("ACTIVE");
    assertThat(back.body().get("applying").asBoolean()).isFalse();
    assertThat(count("select count(*) from product_order")).isEqualTo(3);
  }

  @Test
  void aLineThatIsOverIsLeftAlone() {
    Answer line = working();
    owner()
        .update(
            "update subscription set state = 'TERMINATED', terminated_at = '2027-01-11'"
                + " where tenant_id = ?",
            operator);

    Answer refused = act(line, "suspend", ASKED);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(count("select count(*) from product_order")).isZero();
  }

  private Answer working() {
    owner()
        .update(
            """
            with line as (
              insert into subscription
                (id, tenant_id, row_version, billing_account_id, customer_id, state, access_ref,
                 created_at, activated_at)
              select uuidv7(), tenant_id, 3, id, customer_id, 'ACTIVE', 'DOCK-9', opened_at, opened_at
                from billing_account
               where tenant_id = ?
              returning *
            )
            insert into subscription_item
              (id, tenant_id, subscription_id, offering_version_id, role, from_at)
            select uuidv7(), tenant_id, id, cast(? as uuid), 'MAIN', activated_at from line
            """,
            operator,
            field20);
    String id =
        inside(
            () -> database.sql("select id::text from subscription").query(String.class).single());
    return agent(HttpMethod.GET, LINES + "/" + id, null, null);
  }

  private static List<String> texts(Answer line) {
    return line.body().get("reasons").valueStream().map(reason -> reason.asString()).toList();
  }

  private Answer onlyOrder() {
    Answer list = agent(HttpMethod.GET, ORDERS, null, null);
    assertThat(list.body().get("items")).hasSize(1);
    return agent(
        HttpMethod.GET, ORDERS + "/" + list.body().at("/items/0/id").asString(), null, null);
  }
}
