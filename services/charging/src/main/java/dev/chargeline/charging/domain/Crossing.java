package dev.chargeline.charging.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

public record Crossing(Bucket bucket, Kind kind, BigDecimal ratio, boolean told) {

  public enum Kind {
    WARNING,
    REACHED,
    EXTRA
  }

  private static final BigDecimal ALLOWANCE_WARNS_AT = new BigDecimal("0.8");
  private static final int RATIO_DIGITS = 3;

  public static List<Crossing> between(Bucket before, Bucket after, BigDecimal step) {
    if (after.kind() == Bucket.Kind.WALLET || after.granted().signum() <= 0) {
      return List.of();
    }
    List<Crossing> crossed = new ArrayList<>();
    BigDecimal warnRatio = warnRatio(after);
    if (warnRatio != null && passes(before, after, after.granted().multiply(warnRatio))) {
      crossed.add(new Crossing(after, Kind.WARNING, warnRatio, false));
    }
    if (passes(before, after, after.granted()) || !isFull(before, step) && isFull(after, step)) {
      crossed.add(new Crossing(after, Kind.REACHED, BigDecimal.ONE, false));
    }
    BigDecimal extra = after.extraNoticeAmount();
    if (extra != null && after.liftedAt() != null && passes(before, after, extra)) {
      crossed.add(
          new Crossing(
              after,
              Kind.EXTRA,
              extra.divide(after.granted(), RATIO_DIGITS, RoundingMode.CEILING),
              false));
    }
    if (!crossed.isEmpty()) {
      Crossing last = crossed.removeLast();
      crossed.add(new Crossing(after, last.kind(), last.ratio(), true));
    }
    return List.copyOf(crossed);
  }

  private static BigDecimal warnRatio(Bucket bucket) {
    return bucket.kind() == Bucket.Kind.ALLOWANCE ? ALLOWANCE_WARNS_AT : bucket.warnRatio();
  }

  private static boolean passes(Bucket before, Bucket after, BigDecimal mark) {
    return before.used().compareTo(mark) < 0 && after.used().compareTo(mark) >= 0;
  }

  private static boolean isFull(Bucket bucket, BigDecimal step) {
    BigDecimal left = bucket.granted().subtract(bucket.used());
    return left.signum() <= 0 || left.compareTo(step) < 0;
  }
}
