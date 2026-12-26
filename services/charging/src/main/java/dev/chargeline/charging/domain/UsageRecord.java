package dev.chargeline.charging.domain;

import java.time.Instant;
import java.util.UUID;

public record UsageRecord(
    String key,
    UUID line,
    String chargingId,
    Match.Kind kind,
    int ratingGroup,
    long units,
    Instant start,
    Instant end,
    boolean isFinal) {}
