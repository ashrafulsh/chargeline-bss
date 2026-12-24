package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class AccountStateIT extends CustomerTest {

  private Answer customer;
  private Answer account;

  @BeforeEach
  void anAccountWithoutALine() {
    itIs("2027-01-10T09:00:00Z");
    customer = customer(mira());
    account = account(customer.body().at("/accounts/0/id").asString());
  }

  @Test
  void staffMoveAnAccountWithoutALineToItsFinalBillAndBack() {
    account = state("FINAL_BILLING");
    assertThat(state(account)).isEqualTo("FINAL_BILLING");
    account = state("OPEN");
    assertThat(state(account)).isEqualTo("OPEN");
    assertThat(audited("account.change")).isEqualTo(2);
  }

  @Test
  void anOpenAccountCannotBeClosedAtOnce() {
    Answer refused = state("CLOSED");

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.not-settled");
  }

  @Test
  void aClosedAccountStaysClosed() {
    account = state("FINAL_BILLING");
    account = state("CLOSED");
    assertThat(state(account)).isEqualTo("CLOSED");
    assertThat(account.body().get("closedAt").asString()).isEqualTo("2027-01-10T09:00:00Z");

    for (String change :
        new String[] {
          "{\"state\":\"OPEN\"}", "{\"state\":\"FINAL_BILLING\"}", "{\"cycleDay\":2}"
        }) {
      Answer refused = changeAccount(account, change);
      assertThat(refused.status()).isEqualTo(409);
      assertThat(refused.problem()).isEqualTo("account.closed");
    }
  }

  @Test
  void aCustomerIsClosedAfterItsLastAccount() {
    Answer refused = changeCustomer(customer, "{\"state\":\"CLOSED\"}");
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("customer.has-account");

    Answer closed = closed(customer);
    assertThat(closed.body().get("state").asString()).isEqualTo("CLOSED");
    assertThat(open(customer.id(), prepaid()).problem()).isEqualTo("customer.closed");
    assertThat(changeCustomer(closed, "{\"name\":\"Somebody\"}").problem())
        .isEqualTo("customer.closed");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"currency\":\"USD\"}",
        "{\"currency\":\"EUR\"}",
        "{\"zone\":\"UTC\",\"cycleDay\":5}",
        "{\"kind\":\"PREPAID\"}"
      })
  void whatIsFixedIsNotEvenRead(String change) {
    Answer refused = changeAccount(account, change);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("account.currency-fixed");
    assertThat(account(account.id()).body()).isEqualTo(account.body());
  }

  @Test
  void aNewCycleDayCountsFromTheEndOfTheRunningPeriod() {
    account = changeAccount(account, "{\"cycleDay\":15}");
    assertThat(cycle(account)).isEqualTo("1 15 2027-02-01");

    account = changeAccount(account, "{\"cycleDay\":20}");
    assertThat(cycle(account)).isEqualTo("1 20 2027-02-01");

    itIs("2027-01-31T22:59:59Z");
    assertThat(cycle(account(account.id()))).isEqualTo("1 20 2027-02-01");
    itIs("2027-01-31T23:00:00Z");
    assertThat(cycle(account(account.id()))).isEqualTo("20 - -");

    account = changeAccount(account, "{\"cycleDay\":1}");
    assertThat(cycle(account)).isEqualTo("20 1 2027-02-20");
    account = changeAccount(account, "{\"cycleDay\":20}");
    assertThat(cycle(account)).isEqualTo("20 - -");
  }

  @Test
  void termsAndLimitChangeAtOnce() {
    account =
        changeAccount(
            account, "{\"paymentTermsDays\":0,\"creditLimit\":\"0\",\"risk\":\"MEDIUM\"}");

    assertThat(account.body().get("paymentTermsDays").asInt()).isZero();
    assertThat(account.body().get("creditLimit").asString()).isEqualTo("0.00");
    assertThat(account.body().get("risk").asString()).isEqualTo("MEDIUM");
    assertThat(changeAccount(account, "{\"paymentTermsDays\":61}").faults())
        .containsExactly("payment-terms.invalid /paymentTermsDays");
  }

  private Answer state(String state) {
    return changeAccount(account, "{\"state\":\"" + state + "\"}");
  }

  private static String state(Answer account) {
    return account.body().get("state").asString();
  }

  private static String cycle(Answer account) {
    JsonNode body = account.body();
    return body.path("cycleDay").asString()
        + " "
        + body.path("nextCycleDay").asString("-")
        + " "
        + body.path("nextCycleFrom").asString("-");
  }
}
