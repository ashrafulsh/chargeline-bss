package dev.chargeline.rating;

import java.math.BigDecimal;

public record OnTheBill(
    long units, long steps, BigDecimal net, long counterBefore, long counterAfter)
    implements Step {}
