package dev.chargeline.commerce.domain;

public record LineStep(
    LineAction action, SuspensionReason reason, Subscription before, Subscription after) {}
