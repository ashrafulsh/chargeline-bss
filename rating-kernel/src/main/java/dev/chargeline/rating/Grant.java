package dev.chargeline.rating;

import java.util.List;
import java.util.Optional;

public record Grant(long units, long threshold, Optional<Shortage> endedBy, List<Hold> holds)
    implements QuotaDecision {

  public Grant {
    holds = List.copyOf(holds);
  }

  public boolean isLast() {
    return endedBy.isPresent();
  }
}
