package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.application.FalloutCases;
import dev.chargeline.commerce.application.Network;
import dev.chargeline.commerce.application.NetworkTasks;
import dev.chargeline.commerce.application.PrepaidTasks;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

abstract class DrivenCase extends FulfilmentCase {

  record Job(UUID task, String kind, boolean compensation) {}

  static final Person AGENT = new Person("test.person", null);
  static final String CASES = "/api/commerce/v1/fallout-cases";

  private static final int MOST_ROUNDS = 200;
  private static final String JOBS =
      """
      select t.id as task, t.kind, false as compensation
        from order_task t join product_order r on r.id = t.order_id
       where t.state = 'RUNNING' and r.state = 'IN_PROGRESS' and t.not_before is null
         and (t.kind like 'NETWORK%' or t.kind = 'COLLECT_PREPAID')
      union all
      select t.id, t.kind, true from order_task t
       where t.undo_state = 'OPEN' and t.not_before is null
      """;

  private static SmartLifecycle workers;

  @Autowired NetworkTasks tasks;
  @Autowired PrepaidTasks payments;
  @Autowired FalloutCases cases;
  TestCharging charging;

  @BeforeEach
  void aWalletOfItsOwn() {
    charging = TestCharging.of(operator);
  }

  @BeforeEach
  void theTestIsTheWorker(@Autowired List<SmartLifecycle> all) {
    workers =
        all.stream()
            .filter(one -> one.getClass().getSimpleName().equals("JobWorkers"))
            .findFirst()
            .orElseThrow();
    workers.stop();
  }

  @AfterAll
  static void theWorkersGoOn() {
    workers.start();
  }

  <T> T asOperator(Supplier<T> work) {
    return TenantContext.call(operator, work::get);
  }

  List<Job> jobs() {
    return inside(() -> database.sql(JOBS).query(Job.class).list());
  }

  boolean drive(Job job) {
    return asOperator(
        () -> {
          if (job.kind().equals("COLLECT_PREPAID")) {
            payments.work(job.task(), job.compensation());
            return true;
          }
          try {
            tasks.work(job.task(), job.compensation());
            return true;
          } catch (Network.Silent silent) {
            return false;
          }
        });
  }

  void driveAll() {
    jobs().forEach(this::drive);
  }

  @Override
  void settle() {
    for (int round = 0; round < MOST_ROUNDS; round++) {
      work();
      driveAll();
      if (count(OPEN_WORK) == 0) {
        return;
      }
    }
    assertThat(rows("select kind || ' ' || state || ' ' || attempts from order_task")).isNull();
  }

  Answer cancel(Answer order) {
    return cancel("agent", order);
  }

  Answer cancel(String role, Answer order) {
    return call(role, HttpMethod.POST, ORDERS + "/" + order.id() + "/cancel", null, null);
  }

  String openCase() {
    return rows("select id::text from fallout_case where state <> 'RESOLVED'").getFirst();
  }

  static ObjectNode repair(String repair) {
    return JSON.createObjectNode().put("repair", repair).put("reason", "Seen by a test.");
  }

  Answer repair(String id, ObjectNode repair) {
    return repair("order-operator", id, repair);
  }

  Answer repair(String role, String id, ObjectNode repair) {
    return call(role, HttpMethod.POST, CASES + "/" + id + "/repair", null, repair);
  }

  Answer repaired(ObjectNode repair) {
    Answer done = repair(openCase(), repair);
    assertThat(done.status()).as(String.valueOf(done.body())).isEqualTo(200);
    settle();
    return done;
  }

  List<String> taskStates(Answer order) {
    return rows(
        "select kind || ' ' || state || coalesce(' ' || undo_state, '') from order_task"
            + " where order_id = '"
            + order.id()
            + "' order by place");
  }

  String orderState(Answer order) {
    return state(readOrder(order));
  }
}
