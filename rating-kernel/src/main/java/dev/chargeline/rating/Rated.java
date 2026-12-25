package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public record Rated(PriceRule price, List<Step> steps, List<Counted> counted, Counter counter)
    implements RatingResult {

  private static final BigDecimal NOTHING = Rounding.exact(BigDecimal.ZERO);

  public Rated {
    steps = List.copyOf(steps);
    counted = List.copyOf(counted);
  }

  public BigDecimal net() {
    return steps.stream()
        .map(
            step ->
                switch (step) {
                  case FromWallet paid -> paid.net();
                  case OnTheBill billed -> billed.net();
                  case FromAllowance _, Unfunded _ -> NOTHING;
                })
        .reduce(NOTHING, BigDecimal::add);
  }

  public BigDecimal fromWallet() {
    return steps.stream()
        .map(step -> step instanceof FromWallet paid ? paid.gross() : NOTHING)
        .reduce(NOTHING, BigDecimal::add);
  }

  public Optional<Unfunded> unfunded() {
    return steps.stream().filter(Unfunded.class::isInstance).map(Unfunded.class::cast).findFirst();
  }
}
