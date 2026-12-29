package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Arrangement.NewEnd;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.Uuid7;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class BalanceBook {

  public static final class LimitReached extends RuntimeException {

    private static final long serialVersionUID = 1L;

    LimitReached(UUID bucket) {
      super("The limit " + bucket + " has no room for this reservation.");
    }
  }

  private static final String AT_ONCE = "250ms";

  private final BucketTable buckets;
  private final Charges charges;
  private final Clock clock;
  private final Timer waits;

  BalanceBook(BucketTable buckets, Charges charges, Clock clock, MeterRegistry metrics) {
    this.buckets = buckets;
    this.charges = charges;
    this.clock = clock;
    this.waits =
        Timer.builder("cl.bucket.lock.wait")
            .publishPercentileHistogram()
            .maximumExpectedValue(Duration.ofSeconds(5))
            .register(metrics);
  }

  public Optional<Account> lock(UUID account) {
    return waits.record(() -> buckets.lock(account));
  }

  public Optional<Account> lockAtOnce(UUID account) {
    buckets.waitAtMost(AT_ONCE);
    return lock(account);
  }

  public Optional<Account> look(UUID account) {
    return buckets.look(account);
  }

  public List<Bucket> living(Account account, Instant now) {
    return buckets.living(account.id(), now);
  }

  public Bucket wallet(Account account, Instant now) {
    return living(account, now).stream()
        .filter(bucket -> bucket.kind() == Bucket.Kind.WALLET)
        .findFirst()
        .orElseThrow();
  }

  public void open(List<Bucket> made) {
    if (!made.isEmpty()) {
      buckets.insert(made);
      post(
          made.stream()
              .filter(bucket -> bucket.granted().signum() != 0)
              .map(Movement::grant)
              .toList());
    }
  }

  Set<UUID> stillUsed(List<UUID> ids, Instant since) {
    return ids.isEmpty() ? Set.of() : buckets.stillUsed(ids, since);
  }

  void openCaps(List<Bucket> caps) {
    Set<String> known = buckets.known(caps);
    open(caps.stream().filter(cap -> !known.contains(cap.sourceRef())).toList());
  }

  public int post(List<Movement> movements) {
    if (movements.isEmpty()) {
      return 0;
    }
    BucketTable.Moved moved = buckets.move(movements);
    if (moved.stopsAtItsLimit() != null) {
      throw new LimitReached(moved.stopsAtItsLimit());
    }
    return moved.count();
  }

  public void end(List<NewEnd> ends) {
    if (!ends.isEmpty()) {
      buckets.end(ends);
    }
  }

  public void lift(UUID cap, Instant now) {
    buckets.lift(cap, now);
  }

  public void pay(Account account, UUID wallet, List<Charge> fixed) {
    post(
        fixed.stream()
            .map(
                charge ->
                    Movement.used(
                        wallet,
                        Movement.Kind.valueOf(charge.source().name()),
                        charge.gross(),
                        charge.id()))
            .toList());
    charges.record(account, fixed);
  }

  public List<Charge> reverse(Account account, Charge.Source source, List<String> refs) {
    List<Charge> found = charges.of(account, source, refs);
    if (found.isEmpty()) {
      return found;
    }
    Instant now = clock.instant();
    UUID wallet = wallet(account, now).id();
    List<Charge> back = found.stream().map(charge -> charge.reversed(Uuid7.at(now))).toList();
    post(
        back.stream()
            .map(
                charge ->
                    Movement.used(
                        wallet, Movement.Kind.REVERSAL, charge.gross(), charge.reverses()))
            .toList());
    charges.record(account, back);
    return back;
  }
}
