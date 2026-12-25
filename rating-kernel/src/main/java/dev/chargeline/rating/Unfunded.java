package dev.chargeline.rating;

import java.math.BigDecimal;

public record Unfunded(long units, Shortage reason, BigDecimal listValue) implements Step {}
