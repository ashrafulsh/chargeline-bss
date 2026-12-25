package dev.chargeline.rating;

import java.time.Instant;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;

public record Allowance(
    UUID id,
    UsageUnit unit,
    Set<RatingGroup> groups,
    Instant validFrom,
    Instant validTo,
    int priority,
    long available,
    boolean shared)
    implements BucketView {

  static final Comparator<Allowance> FUNDING_ORDER =
      Comparator.comparing(Allowance::validTo)
          .thenComparingInt(Allowance::priority)
          .thenComparing(Allowance::id);

  public Allowance {
    groups = Checks.groupsOf(unit, groups);
    Checks.holds(validFrom, validTo);
    Checks.units("an allowance", available, 0, Checks.MOST_UNITS);
  }
}
