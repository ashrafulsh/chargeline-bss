package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SeededStateSequenceTest {

  private static final int SEQUENCES = 10_000;
  private static final int LONGEST = 20;

  @Test
  void theStateIsAlwaysThatOfTheLastStepAndVersionsRiseByOne() {
    long seed = Long.getLong("seed", System.nanoTime());
    System.out.println("SeededStateSequenceTest seed " + seed);
    Random random = new Random(seed);
    for (int sequence = 0; sequence < SEQUENCES; sequence++) {
      follow(random, "seed " + seed + ", sequence " + sequence);
    }
  }

  private static void follow(Random random, String place) {
    Subscription line = Lines.created(Lines.FIELD_20);
    List<LineStep> history = new ArrayList<>();
    Instant now = Lines.START;
    for (int count = random.nextInt(LONGEST); count > 0; count--) {
      LineAction action = LineAction.values()[random.nextInt(LineAction.values().length)];
      SuspensionReason reason =
          SuspensionReason.values()[random.nextInt(SuspensionReason.values().length)];
      now = now.plusMillis(random.nextInt(3));
      try {
        LineStep step = apply(line, action, reason, now);
        assertThat(step.before()).as(place).isEqualTo(line);
        history.add(step);
        line = step.after();
      } catch (LineRefused refused) {
        assertThat(refused.reason()).as(place).isNotNull();
      }
      check(line, history, place);
    }
  }

  private static void check(Subscription line, List<LineStep> history, String place) {
    SubscriptionState last =
        history.isEmpty() ? SubscriptionState.CREATED : history.getLast().after().state();
    assertThat(line.state()).as(place).isEqualTo(last);
    assertThat(line.version()).as(place).isEqualTo(1L + history.size());
    assertThat(line.state() == SubscriptionState.SUSPENDED && line.reasons().isEmpty())
        .as(place)
        .isFalse();
    assertThat(line.state() == SubscriptionState.ACTIVE && !line.reasons().isEmpty())
        .as(place)
        .isFalse();
    List<LineItem> plans =
        line.items().stream().filter(item -> item.role() == LineItem.Role.MAIN).toList();
    for (int next = 1; next < plans.size(); next++) {
      assertThat(plans.get(next - 1).to()).as(place).isEqualTo(plans.get(next).from());
    }
    assertThat(line.items())
        .as(place)
        .allMatch(item -> item.to() == null || item.to().isAfter(item.from()));
    assertThat(line.items().stream().allMatch(item -> item.to() != null))
        .as(place)
        .isEqualTo(line.state().isOver());
  }

  private static LineStep apply(
      Subscription line, LineAction action, SuspensionReason reason, Instant now) {
    return switch (action) {
      case ACCEPT -> line.accept();
      case ACTIVATE -> line.activate(now);
      case CANCEL -> line.cancel(now);
      case SUSPEND -> line.suspend(reason);
      case RESUME -> line.resume(reason);
      case CHANGE_OFFER -> line.changeTo(UUID.randomUUID(), Lines.FIELD_35, now, now);
      case TERMINATE -> line.terminate(now.plusMillis(5));
      case WITHDRAW -> line.withdraw(now);
      case END -> line.end(now);
    };
  }
}
