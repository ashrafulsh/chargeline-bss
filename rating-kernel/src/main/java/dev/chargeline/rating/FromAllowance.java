package dev.chargeline.rating;

import java.util.UUID;

public record FromAllowance(UUID bucket, long units, long before, long after) implements Step {}
