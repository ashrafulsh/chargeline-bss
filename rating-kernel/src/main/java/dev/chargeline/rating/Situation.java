package dev.chargeline.rating;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public record Situation(
    RatingGroup group, Instant at, Optional<Tariff> tariff, Money money, List<BucketView> buckets) {

  public Situation {
    buckets = List.copyOf(buckets);
    if (buckets.stream().map(BucketView::id).distinct().count() != buckets.size()) {
      throw new IllegalArgumentException("a bucket is named twice");
    }
  }

  List<Allowance> allowances() {
    return covering(Allowance.class)
        .filter(bucket -> bucket.available() > 0)
        .sorted(Allowance.FUNDING_ORDER)
        .toList();
  }

  List<Limit> limits() {
    return covering(Limit.class).toList();
  }

  private <B extends BucketView> Stream<B> covering(Class<B> role) {
    return buckets.stream()
        .filter(role::isInstance)
        .map(role::cast)
        .filter(bucket -> bucket.covers(group, at));
  }
}
