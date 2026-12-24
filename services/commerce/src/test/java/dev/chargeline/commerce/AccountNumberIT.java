package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class AccountNumberIT extends CustomerTest {

  @Test
  void twoHundredAtOnceGetTwoHundredNumbers() throws InterruptedException {
    String company = customer(company("Brackwater")).id();
    List<String> customers =
        IntStream.range(0, 4).mapToObj(number -> customer(company("C" + number)).id()).toList();

    List<String> numbers =
        ParentCycleIT.together(
            IntStream.range(0, 200)
                .<Callable<String>>mapToObj(
                    call ->
                        () ->
                            open(customers.get(call % 4), prepaid())
                                .body()
                                .get("number")
                                .asString())
                .toList());

    assertThat(numbers).hasSize(200).doesNotHaveDuplicates().allMatch(it -> it.startsWith("TT-2"));
    assertThat(open(company, prepaid()).body().get("number").asString()).isEqualTo("TT-200201");
  }

  @Test
  void consumersAndBusinessesNeverMeet() {
    String person = customer(person("Mira Thorne")).id();
    open(person, prepaid());
    owner().update("update account_series set next_no = 100000 where tenant_id = ?", operator);

    assertThat(open(person, prepaid()).body().get("number").asString()).isEqualTo("TT-1100000");
    assertThat(open(person, prepaid().put("segment", "BUSINESS")).body().get("number").asString())
        .isEqualTo("TT-200001");
  }

  @Test
  void differentWorkOnTheSameRowsWaitsAndNeverBlocksItself() throws InterruptedException {
    List<Answer> customers =
        IntStream.range(0, 4).mapToObj(number -> customer(mira("Mira " + number))).toList();

    List<Integer> statuses =
        ParentCycleIT.together(
            IntStream.range(0, 160)
                .<Callable<Integer>>mapToObj(
                    call -> () -> work(call % 4, customers.get(call / 4 % 4)).status())
                .toList());

    assertThat(statuses).hasSize(160).contains(200, 201).allMatch(it -> it < 500);
  }

  private Answer work(int kind, Answer customer) {
    String account = customer.body().get("accounts").get(0).get("id").asString();
    return switch (kind) {
      case 0 -> changeCustomer(customer(customer.id()), "{\"name\":\"Mira Thorne\"}");
      case 1 -> changeAccount(account(account), "{\"paymentTermsDays\":20}");
      case 2 -> open(customer.id(), prepaid());
      default -> agent(HttpMethod.POST, CUSTOMERS, null, mira("Somebody else"));
    };
  }

  private static ObjectNode mira(String name) {
    return person(name).set("account", prepaid());
  }
}
