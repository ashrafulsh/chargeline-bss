package dev.chargeline.rating;

import java.util.UUID;

public record UnitHold(UUID bucket, long units) implements Hold {}
