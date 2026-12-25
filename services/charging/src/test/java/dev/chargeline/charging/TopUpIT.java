package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.MessageRefused;
import dev.chargeline.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class TopUpIT extends ChargingTest {

  @Autowired private Outbox outbox;

  @Test
  void theSameEventThreeTimesIsOneCredit() {
    UUID account = account("PREPAID");
    topUp(account, "5.00");
    UUID payment = UUID.randomUUID();
    Envelope captured =
        event("payment.captured", account, payment(payment, account, "TOPUP", "10.00"));

    hears("charging-payments", captured, captured);
    hears("charging-payments", captured);

    assertThat(wallet(account)).isEqualByComparingTo("15.00");
    JsonNode changed = sent("wallet.changed").getLast();
    assertThat(sent("wallet.changed")).hasSize(2);
    assertThat(changed.get("kind").asString()).isEqualTo("TOPUP");
    assertThat(changed.get("sourceId").asString()).isEqualTo(payment.toString());
    assertThat(changed.get("amount").asString()).isEqualTo("10.00");
    everythingAddsUp();
  }

  @Test
  void aPaymentOfAnInvoiceIsNotForTheWallet() {
    UUID account = account("PREPAID");

    hears(
        "charging-payments",
        event(
            "payment.captured", account, payment(UUID.randomUUID(), account, "INVOICE", "10.00")));

    assertThat(wallet(account)).isEqualByComparingTo("0");
  }

  @Test
  void aPaymentThatDoesNotFitIsRefused() {
    UUID prepaid = account("PREPAID");
    UUID postpaid = account("POSTPAID");
    UUID payment = UUID.randomUUID();

    for (var wrong :
        List.of(
            payment(payment, postpaid, "TOPUP", "10.00"),
            payment(payment, prepaid, "TOPUP", "10.00").put("currency", "USD"),
            payment(payment, prepaid, "TOPUP", "0"))) {
      assertThatThrownBy(
              () -> hears("charging-payments", event("payment.captured", prepaid, wrong)))
          .isInstanceOf(MessageRefused.class);
    }
    assertThat(wallet(prepaid)).isEqualByComparingTo("0");
  }

  @Test
  void aBusyAccountGetsItsTopUpAndNoDeadLetterIsMade() throws Exception {
    UUID account = account("PREPAID");
    CountDownLatch locked = new CountDownLatch(1);
    CompletableFuture<Void> busy =
        CompletableFuture.runAsync(
            () ->
                owner()
                    .execute(
                        (java.sql.Connection connection) -> {
                          connection.setAutoCommit(false);
                          try (var lock =
                                  connection.prepareStatement(
                                      "select from charging_account where id = ? for update");
                              var pause = connection.prepareStatement("select pg_sleep(3)")) {
                            lock.setObject(1, account);
                            lock.execute();
                            locked.countDown();
                            pause.execute();
                            connection.commit();
                          }
                          return null;
                        }));
    locked.await();

    doInside(
        () ->
            outbox.publish(
                RECEIVABLES,
                List.of(
                    new Message(
                        account.toString(),
                        "payment.captured",
                        1,
                        payment(UUID.randomUUID(), account, "TOPUP", "10.00")))));

    assertThat(wallet(account)).isEqualByComparingTo("0");
    await().atMost(PATIENCE).until(() -> wallet(account).compareTo(BigDecimal.TEN) == 0);
    busy.join();
    await()
        .during(Duration.ofSeconds(1))
        .atMost(PATIENCE)
        .until(() -> wallet(account).compareTo(BigDecimal.TEN) == 0);
    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from balance_entry where tenant_id = ?", Long.class, operator))
        .isEqualTo(1);
  }

  @Test
  void everythingArrivesOverTheTopicsOfTheOthers() {
    UUID plan = plan("20.00", 5120);
    UUID account = UUID.randomUUID();
    UUID line = UUID.randomUUID();
    var facts =
        Stream.of(
                new Message(
                    account.toString(), "account.created", 1, accountFacts(account, "POSTPAID")),
                new Message(
                    account.toString(),
                    "subscription.activated",
                    1,
                    lineFacts(account, line, "ACTIVE", main(plan, "2026-12-01T00:00:00Z"))))
            .toList();

    doInside(() -> outbox.publish(ACCOUNTS, facts));

    await().atMost(PATIENCE).until(() -> !allowances(account).isEmpty());
  }

  @Test
  void onePaymentIsForOneWallet() {
    UUID first = account("PREPAID");
    UUID second = account("PREPAID");
    UUID payment = UUID.randomUUID();

    for (UUID account : List.of(first, second)) {
      hears(
          "charging-payments",
          event("payment.captured", account, payment(payment, account, "TOPUP", "10.00")));
    }

    assertThat(wallet(first)).isEqualByComparingTo("10.00");
    assertThat(wallet(second)).isEqualByComparingTo("0");
    assertThat(sent("wallet.changed")).hasSize(1);
  }

  @Test
  void aPaymentWithoutAPurposeOrWithAPartOfACentIsRefused() {
    UUID account = account("PREPAID");
    var part = payment(UUID.randomUUID(), account, "TOPUP", "1.001");
    var nothing = payment(UUID.randomUUID(), account, "TOPUP", "1.00");
    nothing.remove("purpose");

    for (var wrong : List.of(part, nothing)) {
      Envelope captured =
          new Envelope(
              UUID.randomUUID(),
              "payment.captured",
              1,
              operator,
              java.time.Instant.now(),
              account.toString(),
              wrong);
      assertThatThrownBy(() -> hears("charging-payments", captured))
          .isInstanceOf(MessageRefused.class);
    }
    assertThat(wallet(account)).isEqualByComparingTo("0");
  }
}
