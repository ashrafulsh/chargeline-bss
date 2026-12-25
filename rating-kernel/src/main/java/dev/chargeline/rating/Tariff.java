package dev.chargeline.rating;

public record Tariff(PriceRule price, Counter counter) {

  public Tariff {
    if (!counter.key().priceId().equals(price.id())) {
      throw new IllegalArgumentException("this counter belongs to another price: " + counter);
    }
  }
}
