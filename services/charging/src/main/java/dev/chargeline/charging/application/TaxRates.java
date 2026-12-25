package dev.chargeline.charging.application;

import java.math.BigDecimal;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chargeline.tax")
public record TaxRates(Map<String, BigDecimal> displayRate) {

  BigDecimal of(String category) {
    BigDecimal rate = displayRate.get(category);
    if (rate == null) {
      throw new IllegalStateException("no tax rate is set for " + category);
    }
    return rate;
  }
}
