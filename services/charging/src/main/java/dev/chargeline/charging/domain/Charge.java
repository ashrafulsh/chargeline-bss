package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Arrangement.Opening;
import dev.chargeline.charging.domain.Arrangement.Payment;
import dev.chargeline.charging.domain.Arrangement.PeriodKey;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Charge(
    UUID id,
    Source source,
    String sourceRef,
    UUID matchId,
    int ratingVersion,
    UUID accountId,
    UUID subscriptionId,
    Integer ratingGroup,
    Instant eventStart,
    Instant eventEnd,
    BigDecimal units,
    BigDecimal allowanceUnits,
    BigDecimal moneyUnits,
    BigDecimal billedUnits,
    BigDecimal net,
    BigDecimal tax,
    BigDecimal gross,
    String currency,
    UUID offeringVersionId,
    String taxCategory,
    LocalDate periodStart,
    Explanation explanation,
    UUID reverses) {

  public enum Source {
    SESSION,
    EVENT,
    RECORD,
    RENEWAL,
    PURCHASE,
    REVERSAL
  }

  public record Explanation(
      String offer,
      BigDecimal price,
      BigDecimal taxRate,
      Integer days,
      Integer daysInPeriod,
      List<Part> parts) {}

  public record Part(
      Kind kind,
      UUID bucketId,
      BigDecimal units,
      Long steps,
      BigDecimal amount,
      BigDecimal before,
      BigDecimal after) {

    public enum Kind {
      ALLOWANCE,
      WALLET,
      BILL,
      UNFUNDED,
      LIMIT
    }
  }

  public static Charge renewal(UUID id, Account account, Opening opening) {
    Payment payment = opening.payment();
    PeriodKey period = opening.period().key();
    return fixed(
        id,
        Source.RENEWAL,
        period.charged(),
        account,
        period.subscriptionId(),
        opening.from(),
        payment.net(),
        payment.gross(),
        opening.plan().versionId(),
        payment.price().taxCategory(),
        period.periodStart(),
        new Explanation(
            opening.plan().name(),
            payment.price().net(),
            payment.price().taxRate(),
            payment.days(),
            payment.daysInPeriod(),
            null));
  }

  public static Charge purchase(
      UUID id, UUID item, Account account, UUID line, Plan plan, Plan.Price price, Instant now) {
    return fixed(
        id,
        Source.PURCHASE,
        item.toString(),
        account,
        line,
        now,
        price.net(),
        price.gross(),
        plan.versionId(),
        price.taxCategory(),
        account.cycle().at(now).days().start(),
        new Explanation(plan.name(), price.net(), price.taxRate(), null, null, null));
  }

  private static Charge fixed(
      UUID id,
      Source source,
      String ref,
      Account account,
      UUID line,
      Instant at,
      BigDecimal net,
      BigDecimal gross,
      UUID offer,
      String taxCategory,
      LocalDate period,
      Explanation explanation) {
    return new Charge(
        id,
        source,
        ref,
        null,
        1,
        account.id(),
        line,
        null,
        at,
        at,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        net,
        gross.subtract(net),
        gross,
        account.currency(),
        offer,
        taxCategory,
        period,
        explanation,
        null);
  }

  public Charge reversed(UUID by) {
    return new Charge(
        by,
        Source.REVERSAL,
        id.toString(),
        matchId,
        ratingVersion,
        accountId,
        subscriptionId,
        ratingGroup,
        eventStart,
        eventEnd,
        units.negate(),
        allowanceUnits.negate(),
        moneyUnits.negate(),
        billedUnits.negate(),
        net.negate(),
        tax.negate(),
        gross.negate(),
        currency,
        offeringVersionId,
        taxCategory,
        periodStart,
        explanation,
        id);
  }
}
