package dev.chargeline.rating;

public record Counter(CounterKey key, long units) {

  public Counter {
    Checks.units("a counter", units, 0, 2 * Checks.MOST_UNITS);
  }

  Counter plus(long more) {
    return new Counter(key, units + more);
  }
}
