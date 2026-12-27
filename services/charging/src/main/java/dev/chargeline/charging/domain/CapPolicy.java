package dev.chargeline.charging.domain;

import java.math.BigDecimal;
import java.util.List;

public record CapPolicy(
    String code,
    List<Integer> ratingGroups,
    BigDecimal defaultAmount,
    BigDecimal warnRatio,
    BigDecimal extraNoticeAmount) {}
