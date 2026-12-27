package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.Bucket.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

class ThresholdJumpTest {

  @Test
  void aJumpOverBothMarksTellsOnlyTheSecond() {
    CapWorld world = new CapWorld().with(Kind.ALLOWANCE, "1000", "700", null);

    assertThat(marks(world.reports(300).crossings())).containsExactly("0.8 false", "1 true");
  }

  @Test
  void eachMarkIsPassedOnce() {
    CapWorld world = new CapWorld().with(Kind.ALLOWANCE, "1000", "0", null);

    assertThat(world.reports(799).crossings()).isEmpty();
    assertThat(marks(world.reports(1).crossings())).containsExactly("0.8 true");
    assertThat(world.reports(199).crossings()).isEmpty();
    assertThat(marks(world.reports(1).crossings())).containsExactly("1 true");
  }

  @Test
  void aCapThatIsJumpedOverTellsOnlyThatItIsReached() {
    CapWorld world =
        new CapWorld().with(Kind.CREDIT, "200", "0", null).with(Kind.CAP, "50", "35", null);

    assertThat(marks(world.reports(7_500 * CapWorld.STEP).crossings()))
        .containsExactly("0.8 false", "1 true");
  }

  @Test
  void theCreditLimitIsReachedOnce() {
    CapWorld world = new CapWorld().with(Kind.CREDIT, "200", "199.998", null);

    assertThat(marks(world.reports(5 * CapWorld.STEP).crossings())).containsExactly("1 true");
    assertThat(world.reports(CapWorld.STEP).crossings()).isEmpty();
    assertThat(world.bucket(Kind.CREDIT).used()).isEqualByComparingTo("200.010");
  }

  @Test
  void aLimitThatWasTooSmallForTheLastStepIsReachedWhenItIsPassed() {
    CapWorld world = new CapWorld().with(Kind.CREDIT, "200", "199.999", null);

    assertThat(marks(world.reports(CapWorld.STEP).crossings())).containsExactly("1 true");
  }

  private static List<String> marks(List<Crossing> crossings) {
    return crossings.stream().map(one -> one.ratio().toPlainString() + " " + one.told()).toList();
  }
}
