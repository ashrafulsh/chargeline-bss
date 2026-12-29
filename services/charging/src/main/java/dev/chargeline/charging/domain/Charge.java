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
    LocalDate periodEnd,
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
      List<Part> parts,
      Long onlineUnits,
      Long recordUnits,
      String reason) {

    Explanation(
        String offer,
        BigDecimal price,
        BigDecimal taxRate,
        Integer days,
        Integer daysInPeriod,
        List<Part> parts) {
      this(offer, price, taxRate, days, daysInPeriod, parts, null, null, null);
    }

    Explanation of(Match match) {
      return new Explanation(
          offer,
          price,
          taxRate,
          days,
          daysInPeriod,
          parts,
          match.onlineUnits(),
          match.recordUnits(),
          reason);
    }

    Explanation because(String why) {
      return new Explanation(
          offer, price, taxRate, days, daysInPeriod, parts, onlineUnits, recordUnits, why);
    }
  }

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

    BigDecimal taken() {
      return switch (kind) {
        case ALLOWANCE -> units;
        case WALLET, LIMIT -> amount;
        case BILL, UNFUNDED -> BigDecimal.ZERO;
      };
    }
  }

  public boolean isUsage() {
    return ratingGroup != null && source != Source.REVERSAL;
  }

  public List<Movement> givingBack() {
    return explanation.parts().stream()
        .filter(part -> part.taken().signum() != 0)
        .map(
            part ->
                Movement.used(part.bucketId(), Movement.Kind.REVERSAL, part.taken().negate(), id))
        .toList();
  }

  public Charge reversed(UUID by, String why) {
    return reversed(by, explanation.because(why));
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
        opening.period().periodEnd(),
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
        account.cycle().at(now).days().end(),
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
      LocalDate periodStart,
      LocalDate periodEnd,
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
        periodStart,
        periodEnd,
        explanation,
        null);
  }

  public Charge reversed(UUID by) {
    return reversed(by, explanation);
  }

  private Charge reversed(UUID by, Explanation told) {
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
        periodEnd,
        told,
        id);
  }
}
