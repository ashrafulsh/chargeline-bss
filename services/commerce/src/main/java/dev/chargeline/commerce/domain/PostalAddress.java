package dev.chargeline.commerce.domain;

import java.util.List;

public record PostalAddress(List<String> lines, String postalCode, String city, String country) {}
