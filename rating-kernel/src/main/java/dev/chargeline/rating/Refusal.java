package dev.chargeline.rating;

public record Refusal(Shortage shortage) implements QuotaDecision {}
