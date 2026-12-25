package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class DoubleSubmitIT extends OrderTest {

  @Test
  void tenClicksAreOneOrder() throws InterruptedException {
    Answer draft = previewed(newLineOf(field20));
    String key = UUID.randomUUID().toString();
    String person = as("agent");

    List<Integer> answers =
        together(
            IntStream.range(0, 10)
                .<Callable<Integer>>mapToObj(click -> () -> submit(draft, person, key))
                .toList());

    assertThat(answers).contains(202).isSubsetOf(202, 409);
    assertThat(submit(draft, person, key)).isEqualTo(202);
    assertOneOrder();
  }

  @Test
  void tenPeopleAreOneOrder() throws InterruptedException {
    Answer draft = previewed(newLineOf(field20));

    List<Integer> answers =
        together(
            IntStream.range(0, 10)
                .<Callable<Integer>>mapToObj(
                    person -> () -> submit(draft, as("agent"), UUID.randomUUID().toString()))
                .toList());

    assertThat(answers.stream().filter(status -> status == 202)).hasSize(1);
    assertThat(answers).isSubsetOf(202, 412);
    assertOneOrder();
  }

  private int submit(Answer draft, String person, String key) {
    return client
        .post()
        .uri(ORDERS + "/" + draft.id() + "/submit")
        .headers(
            headers -> {
              headers.setBearerAuth(person);
              headers.set("Idempotency-Key", key);
              headers.set(HttpHeaders.IF_MATCH, draft.tag());
            })
        .exchange()
        .returnResult()
        .getStatus()
        .value();
  }

  private void assertOneOrder() {
    assertThat(count("select count(*) from order_task")).isEqualTo(5);
    assertThat(
            count(
                "select count(*) from outbox_event where type = 'order.state-changed'"
                    + " and tenant_id = ?",
                operator))
        .isEqualTo(1);
    assertThat(count("select next_no - 1 from account_series where prefix = 'TT-O'")).isEqualTo(1);
  }
}
