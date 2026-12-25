package dev.chargeline.rating;

public sealed interface QuotaDecision permits Grant, Refusal, NoPrice {}
