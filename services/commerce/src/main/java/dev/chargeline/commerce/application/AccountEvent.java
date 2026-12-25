package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.AccountKind;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.platform.core.CycleDay;
import dev.chargeline.platform.messaging.Message;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record AccountEvent(
    UUID accountId,
    UUID customerId,
    String customerName,
    long version,
    String number,
    AccountKind kind,
    String currency,
    String zone,
    int cycleDay,
    Integer nextCycleDay,
    LocalDate nextCycleFrom,
    LocalDate cycleFrom,
    int paymentTermsDays,
    BigDecimal creditLimit,
    CustomerSegment segment,
    AccountState state,
    Instant openedAt,
    Instant closedAt) {

  static Message created(BillingAccount account, Instant now) {
    return message("account.created", account, now);
  }

  static Message changed(BillingAccount account, Instant now) {
    return message("account.changed", account, now);
  }

  private static Message message(String type, BillingAccount account, Instant now) {
    return new Message(account.id().toString(), type, 1, facts(account, now));
  }

  static JsonNode facts(BillingAccount account, Instant now) {
    CycleDay cycle = account.cycle(now);
    return OfferTable.JSON.valueToTree(
        new AccountEvent(
            account.id(),
            account.customerId(),
            account.customerName(),
            account.version(),
            account.number(),
            account.kind(),
            account.currency(),
            account.zone(),
            cycle.day(),
            cycle.next(),
            cycle.nextFrom(),
            account.cycleFrom(now),
            account.paymentTermsDays(),
            account.creditLimit(),
            account.segment(),
            account.state(),
            account.openedAt(),
            account.closedAt()));
  }
}
