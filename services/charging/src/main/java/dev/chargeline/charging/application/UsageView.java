package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Charge;
import java.util.UUID;

public record UsageView(Charge charge, String line, boolean late, UUID reversedBy) {}
