package dev.chargeline.commerce.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class MessageValues {

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);
  private static final BigDecimal STEP = BigDecimal.valueOf(1024);
  private static final BigDecimal MINUTE = BigDecimal.valueOf(60);
  private static final String[] SIZES = {"KiB", "MiB", "GiB", "TiB"};

  private MessageValues() {}

  public static String money(BigDecimal amount, String currency) {
    return amount == null || currency == null
        ? null
        : amount.setScale(OfferVersion.digitsOf(currency), RoundingMode.DOWN).toPlainString()
            + " "
            + currency;
  }

  public static String day(Instant moment, ZoneId zone) {
    return moment == null ? null : DAY.format(moment.atZone(zone));
  }

  public static String amount(UsageGroup.Unit unit, BigDecimal amount) {
    if (unit == null || amount == null) {
      return null;
    }
    return switch (unit) {
      case BYTE -> data(amount);
      case SECOND -> plain(amount.divide(MINUTE, 0, RoundingMode.DOWN)) + " minutes";
      case MESSAGE -> plain(amount) + " messages";
    };
  }

  private static String data(BigDecimal bytes) {
    BigDecimal size = bytes.divide(STEP);
    int step = 0;
    while (size.compareTo(STEP) >= 0 && step < SIZES.length - 1) {
      size = size.divide(STEP);
      step++;
    }
    return plain(size.setScale(1, RoundingMode.DOWN)) + " " + SIZES[step];
  }

  private static String plain(BigDecimal number) {
    return number.stripTrailingZeros().toPlainString();
  }
}
