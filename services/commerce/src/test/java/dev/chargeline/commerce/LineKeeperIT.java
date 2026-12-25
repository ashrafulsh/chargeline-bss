package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.application.LineKeeper;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("long")
class LineKeeperIT extends LineTest {

  @Autowired private LineKeeper keeper;
  @Autowired private MeterRegistry metrics;

  @Test
  void aLineEndsWhenItsLastDayIsOver() {
    Answer line = act(line(), "terminate", "{\"on\":\"2027-01-20\"}");
    itIs("2027-01-20T22:59:59Z");
    keeper.work();
    assertThat(state(read(line))).isEqualTo("PENDING_TERMINATE");

    itIs("2027-01-20T23:04:00Z");
    keeper.work();
    keeper.work();
    settle();

    Answer ended = read(line);
    assertThat(state(ended)).isEqualTo("TERMINATED");
    assertThat(ended.tag()).isEqualTo("\"5\"");
    assertThat(ended.body().get("terminatedAt").asString()).isEqualTo("2027-01-20T23:00:00Z");
    assertThat(texts(ended, "items", "to")).containsExactly("2027-01-20T23:00:00Z");
    assertThat(texts(ended, "history", "action", "actor", "at").getFirst())
        .isEqualTo("END commerce 2027-01-20T23:04:00Z");
    assertThat(state(account(account))).isEqualTo("FINAL_BILLING");
  }

  @Test
  void everyLineEndsHoweverManyEndOnOneDay() {
    act(line(), "terminate", "{\"on\":\"2027-01-20\"}");
    owner()
        .update(
            """
            insert into subscription (id, tenant_id, row_version, billing_account_id, customer_id, state,
                                      access_ref, created_at, activated_at, terminate_at)
            select uuidv7(), tenant_id, 4, billing_account_id, customer_id, state,
                   'FTTH-' || place, created_at, activated_at, terminate_at
              from subscription, generate_series(1, 249) place
             where tenant_id = ?
            """,
            operator);
    owner()
        .update(
            """
            insert into subscription_item (id, tenant_id, subscription_id, offering_version_id, role, from_at)
            select uuidv7(), s.tenant_id, s.id, i.offering_version_id, 'MAIN', i.from_at
              from subscription s
              join subscription_item i on i.tenant_id = s.tenant_id
             where s.tenant_id = ? and s.id <> i.subscription_id
            """,
            operator);
    everyLineHasAnOrderToEnd();
    itIs("2027-01-20T23:00:00Z");

    keeper.work();
    settle();

    assertThat(count("select count(*) from subscription where state = 'TERMINATED'"))
        .isEqualTo(250);
  }

  private void everyLineHasAnOrderToEnd() {
    owner()
        .update(
            """
            with first as (
              select r.* from product_order r
                join product_order_item i on i.order_id = r.id and i.action = 'DELETE'
               where r.tenant_id = ?
            ), orders as (
              insert into product_order
                (id, tenant_id, number, customer_id, billing_account_id, channel, state, created_at,
                 changed_at, submitted_at)
              select s.id, s.tenant_id, 'C-' || s.access_ref, s.customer_id, s.billing_account_id,
                     'STAFF', 'ACKNOWLEDGED', first.created_at, first.changed_at, first.submitted_at
                from subscription s, first
               where s.tenant_id = first.tenant_id and s.access_ref is not null
            ), items as (
              insert into product_order_item
                (id, tenant_id, order_id, line_no, action, subscription_id, change_when, change_on,
                 starts_at, state)
              select s.id, s.tenant_id, s.id, 1, 'DELETE', s.id, 'ON_DATE', '2027-01-20',
                     s.terminate_at, 'OPEN'
                from subscription s, first
               where s.tenant_id = first.tenant_id and s.access_ref is not null
            ), held as (
              insert into open_line_order (tenant_id, subscription_id, mode, order_id)
              select s.tenant_id, s.id, 'WAITING', s.id
                from subscription s, first
               where s.tenant_id = first.tenant_id and s.access_ref is not null
            ), old as (
              select t.*, md5(t.id::text || s.id::text)::uuid as copy, s.id as line
                from order_task t
                join first on first.id = t.order_id
                join subscription s on s.tenant_id = t.tenant_id and s.access_ref is not null
            )
            insert into order_task
              (id, tenant_id, order_id, item_id, place, kind, state, depends_on, not_before)
            select copy, tenant_id, line, line, place, kind, state,
                   array(select md5(before::text || line::text)::uuid
                           from unnest(depends_on) before),
                   not_before
              from old
            """,
            operator);
  }

  @Test
  void holdsAndQuarantinesEnd() {
    reserve("{\"number\":\"+9995500004\"}");
    Answer line = line();
    itIs("2027-01-10T09:10:00Z");
    act(line, "terminate", "{}");

    itIs("2027-01-10T09:30:00Z");
    keeper.work();
    assertThat(numbersIn("AVAILABLE")).isEqualTo(4);
    assertThat(numbersIn("QUARANTINE")).isEqualTo(1);

    itIs("2027-04-10T09:09:59Z");
    keeper.work();
    assertThat(numbersIn("QUARANTINE")).isEqualTo(1);
    itIs("2027-04-10T09:10:00Z");
    keeper.work();
    assertThat(numbersIn("AVAILABLE")).isEqualTo(5);
  }

  @Test
  void anOperatorWhoseRowsAreLockedDoesNotStopTheOthers() {
    reserve("{\"number\":\"+9995500004\"}");
    UUID later = newOperator();
    while (later.toString().compareTo(operator.toString()) < 0) {
      later = newOperator();
    }
    owner()
        .update(
            """
            insert into msisdn (id, tenant_id, number, state, reserved_until, reserved_by)
            select uuidv7(), ?, number, state, reserved_until, reserved_by
              from msisdn where tenant_id = ? and state = 'RESERVED'
            """,
            later,
            operator);
    itIs("2027-01-10T09:30:00Z");

    inside(
        () -> {
          count("select count(*) from (select 1 from msisdn for update) locked");
          CompletableFuture.runAsync(keeper::work).join();
          return null;
        });

    assertThat(numbersIn("RESERVED")).isEqualTo(1);
    operator = later;
    assertThat(numbersIn("AVAILABLE")).isEqualTo(1);
  }

  @Test
  void theDashboardsSeeWhatThereIs() {
    line();
    keeper.work();

    assertThat(metrics.get("cl.subscriptions").tag("state", "ACTIVE").gauge().value()).isPositive();
    assertThat(metrics.get("cl.numbers").tag("state", "ASSIGNED").gauge().value()).isPositive();
    assertThat(metrics.get("cl.numbers.available.least").gauge().value()).isBetween(0.0, 4.0);
  }

  private long numbersIn(String state) {
    return count("select count(*) from msisdn where state = ?", state);
  }
}
