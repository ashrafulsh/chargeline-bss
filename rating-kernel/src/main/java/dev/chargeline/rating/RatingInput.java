package dev.chargeline.rating;

public record RatingInput(Situation situation, long units) {

  public RatingInput {
    Checks.units("usage", units, 0, Checks.MOST_UNITS);
  }
}
