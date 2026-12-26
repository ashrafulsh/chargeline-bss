package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Cycle;
import dev.chargeline.platform.core.CycleDay;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

record AccountRow(
    UUID id,
    UUID customerId,
    Account.Kind kind,
    String currency,
    String zone,
    int cycleDay,
    Integer nextCycleDay,
    LocalDate nextCycleFrom,
    LocalDate cycleFrom,
    BigDecimal creditLimit,
    long sourceVersion,
    Timestamp renewAt,
    long txid) {

  Account account() {
    return new Account(
        id,
        customerId,
        kind,
        currency,
        new Cycle(new CycleDay(cycleDay, nextCycleDay, nextCycleFrom), cycleFrom, ZoneId.of(zone)),
        creditLimit,
        sourceVersion,
        renewAt == null ? null : renewAt.toInstant(),
        txid);
  }
}
