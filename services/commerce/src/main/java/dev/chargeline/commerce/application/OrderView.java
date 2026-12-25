package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;

public record OrderView(OrderRow order, BillingAccount account) {}
