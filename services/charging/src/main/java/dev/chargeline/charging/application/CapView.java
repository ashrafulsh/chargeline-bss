package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.AllowanceUnit;
import dev.chargeline.charging.domain.Bucket;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CapView(UUID accountId, String currency, List<Cap> caps) {

  public record Cap(Bucket bucket, List<Price> prices) {}

  public record Price(
      int ratingGroup, AllowanceUnit unit, long stepUnits, BigDecimal net, BigDecimal gross) {}
}
