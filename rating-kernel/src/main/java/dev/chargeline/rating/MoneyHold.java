package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.UUID;

public record MoneyHold(UUID bucket, BigDecimal amount) implements Hold {}
