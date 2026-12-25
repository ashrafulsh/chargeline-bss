package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.UUID;

public record Counted(UUID limit, BigDecimal net, BigDecimal usedBefore, BigDecimal usedAfter) {}
