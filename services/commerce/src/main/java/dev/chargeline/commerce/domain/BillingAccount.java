package dev.chargeline.commerce.domain;

import dev.chargeline.platform.core.CycleDay;
import dev.chargeline.platform.core.ProrationRule.Period;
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
    LocalDate cycleFrom,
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

  public LocalDate cycleFrom(Instant now) {
    return nextCycleDay != null && cycle(now).next() == null ? nextCycleFrom : cycleFrom;
  }

  public Period period(Instant now) {
    Period period = new CycleDay(cycleDay, nextCycleDay, nextCycleFrom).period(today(now));
    return cycleFrom != null && cycleFrom.isAfter(period.start())
        ? new Period(cycleFrom, period.end())
        : period;
  }

  public Instant midnight(LocalDate day) {
    return day.atStartOfDay(ZoneId.of(zone)).toInstant();
  }

  public LocalDate today(Instant now) {
    return LocalDate.ofInstant(now, ZoneId.of(zone));
  }

  public AccountTerms terms() {
    return new AccountTerms(kind, cycleDay, paymentTermsDays, creditLimit, segment, risk);
  }
}
