package dev.chargeline.rating;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public sealed interface BucketView permits Allowance, Limit {

  UUID id();

  Set<RatingGroup> groups();

  Instant validFrom();

  Instant validTo();

  default boolean covers(RatingGroup group, Instant at) {
    return groups().contains(group) && !at.isBefore(validFrom()) && at.isBefore(validTo());
  }
}
