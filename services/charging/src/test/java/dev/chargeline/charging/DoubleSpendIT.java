package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class DoubleSpendIT extends NetworkTest {

  private static final long SEED = 20270105;
  private static final long ALL = 1024 * MIB;
  private static final int SESSIONS = 64;
  private static final long SECONDS = Long.getLong("chargeline.double-spend.seconds", 60);

  private final AtomicLong mayBeUsed = new AtomicLong();
  private final AtomicLong highest = new AtomicLong();
  private final LongAdder calls = new LongAdder();
  private final LongAdder used = new LongAdder();
  private final LongAdder scarce = new LongAdder();

  @Test
  void sixtyFourSessionsNeverGetMoreThanOneBucketHolds() {
    itIs("2027-01-05T10:00:00Z");
    UUID line = lineWith("0.00", 1024, true, "0");
    long end = System.nanoTime() + SECONDS * 1_000_000_000;
    List<Callable<Boolean>> sessions = new ArrayList<>();
    for (int number = 0; number < SESSIONS; number++) {
      Random random = new Random(SEED + number);
      long id = 5000 + number * 100_000L;
      sessions.add(() -> play(line, random, id, end));
    }

    atTheSameTime(sessions);

    assertThat(calls.sum()).as("calls").isGreaterThan(SECONDS * 20);
    assertThat(scarce.sum()).as("grants cut by what was left").isGreaterThan(SESSIONS);
    assertThat(highest.get()).as("used and granted at once").isLessThanOrEqualTo(ALL);
    assertThat(charged(line)).isEqualTo(used.sum()).isLessThanOrEqualTo(ALL);
    assertThat(allowance(line)).isEqualTo(used.sum() + " 0 " + (ALL - used.sum()));
    assertThat(unfunded()).isEmpty();
    everythingAddsUp();
  }

  private boolean play(UUID line, Random random, long firstId, long end) {
    long id = firstId;
    while (System.nanoTime() < end) {
      Reply created = take(line, BASE, asking(withId(report(1), id++), 10));
      if (created.status() == 403) {
        continue;
      }
      long quota = quotaOf(created);
      int sequence = 2;
      while (random.nextInt(8) > 0 && System.nanoTime() < end) {
        long use = random.nextInt(6) == 0 ? 0 : random.nextLong(quota / 3 + 1);
        ObjectNode report = asking(report(sequence), 10);
        if (use > 0) {
          using(report, 10, sequence, use);
        }
        sequence++;
        reports(quota, use);
        quota = quotaOf(take(line, created.location() + "/update", report));
      }
      long last = random.nextLong(quota / 3 + 1);
      ObjectNode report = using(report(sequence), 10, sequence, last);
      reports(quota, last);
      assertThat(take(line, created.location() + "/release", report).status()).isEqualTo(204);
    }
    return true;
  }

  private Reply take(UUID line, String path, ObjectNode report) {
    calls.increment();
    Reply reply = untilTaken(path, report.put("subscriberIdentifier", subscriber(line)));
    assertThat(reply.status()).as(String.valueOf(reply.body())).isIn(200, 201, 204, 403);
    return reply;
  }

  private void reports(long quota, long use) {
    mayBeUsed.addAndGet(use - quota);
    used.add(use);
  }

  private long quotaOf(Reply reply) {
    JsonNode amount = reply.body().at("/multipleUnitInformation/0/grantedUnit/totalVolume");
    long quota = amount.isNumber() ? amount.asLong() : 0;
    if (quota < 10 * MIB) {
      scarce.increment();
    }
    highest.accumulateAndGet(mayBeUsed.addAndGet(quota), Math::max);
    return quota;
  }
}
