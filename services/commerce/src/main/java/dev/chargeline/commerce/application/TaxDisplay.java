package dev.chargeline.commerce.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chargeline.tax")
public record TaxDisplay(Map<String, BigDecimal> displayRate) {

  public TaxDisplay {
    displayRate = new TreeMap<>(displayRate);
  }

  Set<String> categories() {
    return displayRate.keySet();
  }

  public Optional<BigDecimal> withTax(BigDecimal net, String category, int digits) {
    return Optional.ofNullable(displayRate.get(category))
        .map(rate -> net.multiply(BigDecimal.ONE.add(rate)).setScale(digits, RoundingMode.HALF_UP));
  }
}
