package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalPostgres;
import dev.chargeline.platform.test.LocalServices;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class FalloutIT extends DrivenCase {

  private static final int OTHER_TASKS = 20_000;
  private static final String GROW =
      """
      with others as (
        insert into product_order (id, tenant_id, number, customer_id, billing_account_id, channel,
                                   state, created_at, changed_at, submitted_at, completed_at)
        select uuidv7(), r.tenant_id, 'OTHER-' || n, r.customer_id, r.billing_account_id,
               r.channel, r.state, r.created_at, r.changed_at, r.submitted_at, r.completed_at
          from product_order r cross join generate_series(1, :tasks / 5) n
         where r.id = cast(:order as uuid)
        returning id, tenant_id
      ), items as (
        insert into product_order_item (id, tenant_id, order_id, line_no, action, state)
        select uuidv7(), o.tenant_id, o.id, 1, 'ADD', 'DONE' from others o
        returning id, tenant_id, order_id
      ), added as (
        insert into order_task (id, tenant_id, order_id, item_id, place, kind, state)
        select uuidv7(), i.tenant_id, i.order_id, i.id, n, 'NOTIFY', 'DONE'
          from items i cross join generate_series(1, 5) n
        returning id
      )
      select count(*) from added
      """;
  private static final String TASKS_READ =
      """
      select seq_tup_read + coalesce(idx_tup_fetch, 0)
        from pg_stat_xact_user_tables where relname = 'order_task'
      """;

  @Test
  void aStuckOrderIsSeenAndExplained() {
    Answer order = ordered(newLineOf(field20, endingOn(99)));
    settle();

    Answer list = call("order-operator", HttpMethod.GET, CASES + "?state=OPEN", null, null);
    assertThat(texts(list, "items", "code", "state", "orderNumber"))
        .containsExactly("NET-409-NUMBER OPEN " + readOrder(order).body().get("number").asString());
    Answer one = agent(HttpMethod.GET, CASES + "/" + openCase(), null, null);
    assertThat(one.status()).isEqualTo(200);
    assertThat(one.body().get("repairs").valueStream().map(repair -> repair.asString()))
        .containsExactlyInAnyOrder("CHANGE_NUMBER", "ROLL_BACK");
    assertThat(texts(one, "tries", "answer")).containsExactly("NET-409-NUMBER");
    assertThat(
            call("order-operator", HttpMethod.GET, CASES + "?code=TECH-EXHAUSTED", null, null)
                .body()
                .get("items"))
        .isEmpty();
  }

  @Test
  void aStepDoesNotReadTheTasksOfOtherOrders() throws SQLException {
    Answer finished = ordered(newLineOf(field20));
    settle();
    assertThat(orderState(finished)).isEqualTo("COMPLETED");
    inside(
        () ->
            database
                .sql(GROW)
                .param("order", finished.id())
                .param("tasks", OTHER_TASKS)
                .query(Long.class)
                .single());
    refreshFigures();
    ordered(newLineOf(field20));

    long read =
        inside(
            () -> {
              work();
              return database.sql(TASKS_READ).query(Long.class).single();
            });

    assertThat(read).isPositive().isLessThan(OTHER_TASKS);
  }

  private static void refreshFigures() throws SQLException {
    LocalPostgres postgres = LocalServices.postgres();
    try (Connection connection =
            DriverManager.getConnection(
                postgres.url("commerce"), "postgres", postgres.superuserPassword());
        Statement statement = connection.createStatement()) {
      statement.execute("analyze product_order, product_order_item, order_task");
    }
  }

  @Test
  void anAgentLooksAndDoesNotTouch() {
    ordered(newLineOf(field20, endingOn(99)));
    settle();
    String id = openCase();

    assertThat(agent(HttpMethod.GET, CASES, null, null).status()).isEqualTo(403);
    assertThat(repair("agent", id, repair("ROLL_BACK")).status()).isEqualTo(403);
    assertThat(agent(HttpMethod.POST, CASES + "/" + id + "/assign", null, null).status())
        .isEqualTo(403);
    assertThat(agent(HttpMethod.POST, CASES + "/bulk-retry", null, ids(List.of(id))).status())
        .isEqualTo(403);
  }

  @Test
  void aCaseHasOneOwnerAndEndsOnce() throws InterruptedException {
    ordered(newLineOf(field20, endingOn(99)));
    settle();
    String id = openCase();
    Answer assigned =
        call("order-operator", HttpMethod.POST, CASES + "/" + id + "/assign", null, null);
    assertThat(assigned.body().at("/case/assignee").asString()).isEqualTo("test.person");
    assertThat(assigned.body().at("/case/state").asString()).isEqualTo("ASSIGNED");

    List<Answer> answers =
        together(
            List.of(() -> repair(id, repair("ROLL_BACK")), () -> repair(id, repair("ROLL_BACK"))));

    assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(200, 409);
    assertThat(
            answers.stream().filter(answer -> answer.status() == 409).map(Answer::problem).toList())
        .containsExactly("fallout.closed");
    assertThat(count("select count(*) from audit_entry where action = 'fallout.repair'"))
        .isEqualTo(1);
  }

  @Test
  void aRepairFitsItsCodeAndIsComplete() {
    ordered(newLineOf(field20, endingOn(99)));
    settle();
    String id = openCase();

    assertThat(repair(id, repair("RETRY")).problem()).isEqualTo("fallout.repair-not-allowed");
    assertThat(repair(id, repair("MARK_DONE").put("reference", "NOC-1")).problem())
        .isEqualTo("fallout.repair-not-allowed");
    assertThat(repair(id, repair("CHANGE_NUMBER")).faults())
        .containsExactly("number.missing /msisdnId");
    assertThat(
            repair(id, repair("CHANGE_NUMBER").put("msisdnId", UUID.randomUUID().toString()))
                .problem())
        .isEqualTo("number.not-available");
    assertThat(repair(UUID.randomUUID().toString(), repair("RETRY")).status()).isEqualTo(404);
    assertThat(openCase()).isEqualTo(id);
  }

  @Test
  void whoMarksItDoneNamesTheProof() {
    network.isSilent(true);
    Answer order = ordered(newLineOf(field20));
    settle();
    String id = openCase();

    Answer refused = repair(id, repair("MARK_DONE"));
    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.faults()).containsExactly("reference.missing /reference");

    repaired(repair("MARK_DONE").put("reference", "NOC-4471"));
    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(
            rows("select after ->> 'reference' from audit_entry where action = 'fallout.repair'"))
        .containsExactly("NOC-4471");
  }

  @Test
  void manyAreTriedAgainAtOnce() {
    network.isSilent(true);
    ordered(newLineOf(field20), newLineOf(field20));
    settle();
    List<String> stuck = rows("select id::text from fallout_case");
    assertThat(stuck).hasSize(2);
    network.isLikeTheSandbox();
    network.isSilent(false);

    String unknown = UUID.randomUUID().toString();
    Answer done =
        call(
            "order-operator",
            HttpMethod.POST,
            CASES + "/bulk-retry",
            null,
            ids(List.of(stuck.get(0), unknown, stuck.get(1))));
    settle();

    assertThat(done.status()).as(String.valueOf(done.body())).isEqualTo(200);
    assertThat(done.body().get("again").asInt()).isEqualTo(2);
    assertThat(done.body().at("/left/0").asString()).isEqualTo(unknown);
    assertThat(count("select count(*) from subscription where state = 'ACTIVE'")).isEqualTo(2);
    List<String> tooMany =
        IntStream.range(0, 201).mapToObj(one -> UUID.randomUUID().toString()).toList();
    assertThat(
            call("order-operator", HttpMethod.POST, CASES + "/bulk-retry", null, ids(tooMany))
                .status())
        .isIn(400, 422);
  }

  private static ObjectNode ids(List<String> ids) {
    ObjectNode body = JSON.createObjectNode();
    body.set("ids", JSON.valueToTree(ids));
    return body;
  }
}
