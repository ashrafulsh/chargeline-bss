package dev.chargeline.spike;

import java.time.Instant;
import java.util.UUID;

record Call(
    UUID accountId,
    UUID sessionId,
    long sequence,
    Kind kind,
    long usedUnits,
    long askedUnits,
    Instant callerTime) {

  enum Kind {
    CREATE,
    UPDATE,
    RELEASE
  }

  String content() {
    return accountId + "|" + kind + "|" + usedUnits + "|" + askedUnits;
  }
}
