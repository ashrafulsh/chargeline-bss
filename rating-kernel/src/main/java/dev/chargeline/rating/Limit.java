package dev.chargeline.rating;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record Limit(
    UUID id,
    Kind kind,
    Set<RatingGroup> groups,
    Instant validFrom,
    Instant validTo,
    BigDecimal limit,
    BigDecimal used,
    BigDecimal reserved,
    boolean lifted)
    implements BucketView {

  public enum Kind {
    CAP(Shortage.CAP),
    CREDIT(Shortage.CREDIT);

    private final Shortage shortage;

    Kind(Shortage shortage) {
      this.shortage = shortage;
    }

    Shortage shortage() {
      return shortage;
    }
  }

  public Limit {
    groups = Set.copyOf(groups);
    Checks.holds(validFrom, validTo);
    limit = Checks.amount("a limit", limit);
    used = Checks.amount("the use of a limit", used);
    reserved = Checks.amount("what is reserved on a limit", reserved);
  }

  BigDecimal free() {
    return limit.subtract(used).subtract(reserved);
  }
}
