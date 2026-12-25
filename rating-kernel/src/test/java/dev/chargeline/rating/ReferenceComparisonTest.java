package dev.chargeline.rating;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ReferenceComparisonTest {

  private static final int CASES = 5_000;
  private static final long LARGEST = 2_000;

  @Test
  void agreesWithAnImplementationThatCountsEveryUnit() {
    for (int seed = 0; seed < CASES; seed++) {
      RandomScene scene = RandomScene.of(new Random(seed), LARGEST);
      Rated rated = Scenes.rated(scene.situation(), scene.units());
      StepByStep.Outcome expected = StepByStep.rate(scene.situation(), scene.units());

      assertThat(outcomeOf(rated))
          .as("seed %s, %s", seed, scene)
          .usingRecursiveComparison()
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .isEqualTo(expected);
    }
  }

  private static StepByStep.Outcome outcomeOf(Rated rated) {
    long unfunded = rated.unfunded().map(Unfunded::units).orElse(0L);
    long allowance =
        rated.steps().stream().filter(FromAllowance.class::isInstance).mapToLong(Step::units).sum();
    long all = rated.steps().stream().mapToLong(Step::units).sum();
    return new StepByStep.Outcome(
        allowance,
        all - allowance - unfunded,
        unfunded,
        rated.net(),
        rated.fromWallet(),
        rated.counter().units());
  }
}
