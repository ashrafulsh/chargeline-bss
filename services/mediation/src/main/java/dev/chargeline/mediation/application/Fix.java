package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.FileLine.Usage;

public record Fix(String identifierKind, String identifier, String ratingGroup) {

  static final Fix NONE = new Fix(null, null, null);

  boolean isEmpty() {
    return equals(NONE);
  }

  Fix then(Fix next) {
    return new Fix(
        or(next.identifierKind, identifierKind),
        or(next.identifier, identifier),
        or(next.ratingGroup, ratingGroup));
  }

  Usage over(Usage raw) {
    return new Usage(
        raw.recordId(),
        or(identifierKind, raw.identifierKind()),
        or(identifier, raw.identifier()),
        or(ratingGroup, raw.ratingGroup()),
        raw.start(),
        raw.seconds(),
        raw.uplink(),
        raw.downlink(),
        raw.otherUnits(),
        raw.network(),
        raw.chargingId(),
        raw.part(),
        raw.last());
  }

  private static String or(String wanted, String other) {
    return wanted == null ? other : wanted;
  }
}
