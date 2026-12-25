package dev.chargeline.rating;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

final class Checks {

  static final long MOST_UNITS = 1L << 53;

  private Checks() {}

  static void units(String what, long units, long least, long most) {
    if (units < least || units > most) {
      throw new IllegalArgumentException(
          what + " must be from " + least + " to " + most + ", not " + units);
    }
  }

  static BigDecimal amount(String what, BigDecimal amount) {
    BigDecimal exact = Rounding.exact(amount);
    if (exact.signum() < 0) {
      throw new IllegalArgumentException(what + " must not be negative: " + amount);
    }
    return exact;
  }

  static void holds(Instant from, Instant to) {
    if (!from.isBefore(to)) {
      throw new IllegalArgumentException("a bucket must begin before it ends: " + from);
    }
  }

  static Set<RatingGroup> groupsOf(UsageUnit unit, Set<RatingGroup> groups) {
    if (groups.stream().anyMatch(group -> group.unit() != unit)) {
      throw new IllegalArgumentException("a bucket of " + unit + " cannot cover " + groups);
    }
    return Set.copyOf(groups);
  }
}
