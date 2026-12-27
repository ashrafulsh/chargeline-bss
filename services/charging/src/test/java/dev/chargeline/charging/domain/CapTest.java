package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.Verdict.Code;
import dev.chargeline.charging.domain.Verdict.Quota;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CapTest {

  private final CapWorld world =
      new CapWorld()
          .with(Bucket.Kind.CREDIT, "200", "0", null)
          .with(Bucket.Kind.CAP, "50", "0", null);

  @Test
  void theWarningComesWithTheStepThatReachesFortyEuros() {
    assertThat(world.reports(19_999 * CapWorld.STEP).crossings()).isEmpty();

    Work work = world.reports(CapWorld.STEP);

    assertThat(used()).isEqualByComparingTo("40.00");
    assertThat(work.crossings())
        .singleElement()
        .satisfies(
            one -> {
              assertThat(one.kind()).isEqualTo(Crossing.Kind.WARNING);
              assertThat(one.ratio()).isEqualByComparingTo("0.8");
              assertThat(one.told()).isTrue();
            });
  }

  @Test
  void nothingIsChargedPastFiftyEuros() {
    world.reports(24_999 * CapWorld.STEP);
    assertThat(used()).isEqualByComparingTo("49.998");

    Work last = world.reports(CapWorld.STEP);
    Work past = world.reports(CapWorld.STEP);

    assertThat(last.crossings()).extracting(Crossing::kind).containsExactly(Crossing.Kind.REACHED);
    assertThat(past.charges()).isEmpty();
    assertThat(past.crossings()).isEmpty();
    assertThat(past.unfunded())
        .singleElement()
        .satisfies(
            rest -> {
              assertThat(rest.reason()).isEqualTo(Unpaid.CAP);
              assertThat(rest.units()).isEqualTo(CapWorld.STEP);
              assertThat(rest.valueAtList()).isEqualByComparingTo("0.002");
            });
    assertThat(used()).isEqualByComparingTo("50.00");
    assertThat(world.asks().groups()).isEmpty();
  }

  @Test
  void theLastGrantIsCutToWhatIsLeft() {
    world.with(Bucket.Kind.CAP, "50", "49.90", null);

    assertThat(world.asks().groups())
        .singleElement()
        .satisfies(
            group -> {
              assertThat(group.code()).isEqualTo(Code.SUCCESS);
              Quota quota = group.quota();
              assertThat(quota.units()).isEqualTo(5_120_000);
              assertThat(quota.last()).isTrue();
            });
  }

  @Test
  void aLiftedCapCountsOnAndTellsOnceMore() {
    world.with(Bucket.Kind.CAP, "50", "50", Instant.EPOCH);

    List<Crossing> before = world.reports(24_999 * CapWorld.STEP).crossings();
    Work work = world.reports(CapWorld.STEP);
    List<Crossing> after = world.reports(CapWorld.STEP).crossings();

    assertThat(before).isEmpty();
    assertThat(work.crossings()).extracting(Crossing::kind).containsExactly(Crossing.Kind.EXTRA);
    assertThat(after).isEmpty();
    assertThat(used()).isEqualByComparingTo("100.002");
  }

  @Test
  void withoutItsCapNothingIsGrantedOrChargedFromMoney() {
    CapWorld open =
        new CapWorld().whereRoamingNeedsACap().with(Bucket.Kind.CREDIT, "200", "0", null);

    Work work = open.reports(CapWorld.STEP);

    assertThat(open.asks().result()).isEqualTo(Verdict.Result.NO_QUOTA);
    assertThat(work.charges()).isEmpty();
    assertThat(work.unfunded())
        .singleElement()
        .satisfies(
            rest -> {
              assertThat(rest.reason()).isEqualTo(Unpaid.CAP);
              assertThat(rest.valueAtList()).isEqualByComparingTo("0.002");
            });
  }

  @Test
  void withoutItsCapEvenAnAllowanceGrantsNothing() {
    CapWorld shared =
        new CapWorld().whereRoamingNeedsACap().with(Bucket.Kind.ALLOWANCE, "1000", "0", null);
    assertThat(shared.asks().result()).isEqualTo(Verdict.Result.NO_QUOTA);

    shared.with(Bucket.Kind.CAP, "50", "0", null);
    assertThat(shared.asks().result()).isEqualTo(Verdict.Result.OPENED);
  }

  private BigDecimal used() {
    return world.bucket(Bucket.Kind.CAP).used();
  }
}
