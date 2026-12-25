package dev.chargeline.commerce.domain;

import java.math.BigDecimal;

public record AccountTerms(
    AccountKind kind,
    int cycleDay,
    int paymentTermsDays,
    BigDecimal creditLimit,
    CustomerSegment segment,
    Risk risk) {

  private static final int CONSUMER_TERMS = 14;
  private static final int BUSINESS_TERMS = 30;
  private static final BigDecimal USUAL_LIMIT = new BigDecimal("200.00");

  public static AccountTerms of(
      AccountKind kind,
      int cycleDay,
      Integer paymentTermsDays,
      BigDecimal creditLimit,
      CustomerSegment segment,
      Risk risk) {
    return new AccountTerms(
        kind,
        cycleDay,
        paymentTermsDays != null
            ? paymentTermsDays
            : segment == CustomerSegment.BUSINESS ? BUSINESS_TERMS : CONSUMER_TERMS,
        creditLimit == null && kind == AccountKind.POSTPAID ? USUAL_LIMIT : creditLimit,
        segment,
        risk == null ? Risk.LOW : risk);
  }

  public boolean raisesTheUsualLimit() {
    return raises(USUAL_LIMIT);
  }

  public boolean raisesTheLimitOf(AccountTerms before) {
    return raises(before.creditLimit());
  }

  private boolean raises(BigDecimal limit) {
    return creditLimit != null && creditLimit.compareTo(limit) > 0;
  }
}
