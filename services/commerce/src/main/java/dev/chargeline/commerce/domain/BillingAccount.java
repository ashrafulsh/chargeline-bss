package dev.chargeline.commerce.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

public record BillingAccount(
    UUID id,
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
    int paymentTermsDays,
    BigDecimal creditLimit,
    CustomerSegment segment,
    Risk risk,
    AccountState state,
    Instant openedAt,
    Instant closedAt) {

  public CycleDay cycle(Instant now) {
    return new CycleDay(cycleDay, nextCycleDay, nextCycleFrom).on(today(now));
  }

  public LocalDate today(Instant now) {
    return LocalDate.ofInstant(now, ZoneId.of(zone));
  }

  public AccountTerms terms() {
    return new AccountTerms(kind, cycleDay, paymentTermsDays, creditLimit, segment, risk);
  }
}
