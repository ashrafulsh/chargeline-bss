package dev.chargeline.rating;

import java.util.OptionalLong;

public record QuotaInput(Situation situation, OptionalLong requested, int otherSessions) {

  public QuotaInput {
    requested.ifPresent(units -> Checks.units("a request", units, 1, Checks.MOST_UNITS));
    if (otherSessions < 0) {
      throw new IllegalArgumentException("fewer than no sessions: " + otherSessions);
    }
    if (situation.group() == RatingGroup.ZERO_RATED) {
      throw new IllegalArgumentException("zero rated use needs no quota");
    }
  }
}
