package dev.chargeline.rating;

public record NoPrice(RatingGroup group) implements RatingResult, QuotaDecision {}
