package dev.chargeline.charging.application;

import dev.chargeline.charging.application.NoticeTable.Asked;
import dev.chargeline.charging.application.NoticeTable.Open;
import dev.chargeline.charging.application.NoticeTable.State;
import dev.chargeline.charging.application.NoticeTable.Waiting;
import dev.chargeline.charging.domain.LineChange;
import dev.chargeline.charging.domain.Notice;
import dev.chargeline.charging.domain.Notice.Kind;
import dev.chargeline.charging.domain.NotifyAddress;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.NotYet;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Notices {

  public static final JobQueue QUEUE =
      new JobQueue("charging.notify", Duration.ofSeconds(1), Duration.ofSeconds(30), 100);

  public record Job(UUID noticeId, String clientId, Instant askedAt) {}

  private static final Logger LOG = LoggerFactory.getLogger(Notices.class);
  private static final int MOST_TRIES = 5;
  private static final int AT_ONCE_FOR_ONE = 2;
  private static final Duration LONGEST_WAIT = Duration.ofMinutes(30);
  private static final String NOT_KNOWN_THERE = "UNKNOWN_TO_NETWORK";

  private final NoticeTable table;
  private final SessionEnds ends;
  private final ObjectProvider<NotifyCalls> network;
  private final Outbox outbox;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final MeterRegistry metrics;
  private final boolean isOn;
  private final Map<String, Place> places = new ConcurrentHashMap<>();

  Notices(
      NoticeTable table,
      SessionEnds ends,
      ObjectProvider<NotifyCalls> network,
      Outbox outbox,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics,
      @Value("${chargeline.notify.enabled}") boolean isOn) {
    this.table = table;
    this.ends = ends;
    this.network = network;
    this.outbox = outbox;
    this.transaction = transaction;
    this.clock = clock;
    this.metrics = metrics;
    this.isOn = isOn;
    for (Kind kind : Kind.values()) {
      for (State state : State.values()) {
        counted(kind, state);
      }
    }
  }

  public void linesChanged(List<LineChange> changes) {
    Instant now = clock.instant();
    Map<UUID, Notice> reasons = new HashMap<>();
    Set<UUID> accounts = new HashSet<>();
    for (LineChange change : changes) {
      change
          .notice(now)
          .ifPresent(
              why -> {
                reasons.put(change.lineId(), why);
                accounts.add(change.accountId());
              });
    }
    if (!reasons.isEmpty()) {
      ask(table.ofLines(accounts, reasons.keySet()), session -> reasons.get(session.lineId()));
    }
  }

  public void accountsClosed(List<UUID> accounts) {
    if (!accounts.isEmpty()) {
      ask(table.ofAccounts(accounts), session -> Notice.ACCOUNT_CLOSED);
    }
  }

  void moneyCame(UUID account) {
    ask(table.thatRanOut(account), session -> Notice.MONEY_CAME);
  }

  void capLifted(UUID account) {
    ask(table.thatRanOut(account), session -> Notice.CAP_LIFTED);
  }

  private void ask(List<Open> sessions, Function<Open, Notice> why) {
    if (!isOn) {
      return;
    }
    Instant now = clock.instant();
    List<Asked> asked =
        sessions.stream()
            .filter(Open::canBeTold)
            .map(session -> new Asked(Uuid7.at(now), session, why.apply(session)))
            .toList();
    if (!asked.isEmpty()) {
      table.add(asked, now);
      outbox.enqueue(QUEUE, asked.stream().map(one -> job(one, now)).toList());
    }
    Map<UUID, String> unheard =
        sessions.stream()
            .filter(session -> !session.canBeTold())
            .filter(session -> why.apply(session).kind() == Kind.ABORT_CHARGING)
            .collect(Collectors.toMap(Open::id, session -> why.apply(session).name()));
    if (!unheard.isEmpty()) {
      ends.abort(unheard, now);
    }
  }

  private static Message job(Asked asked, Instant now) {
    Open session = asked.session();
    return new Message(
        session.id().toString(), "session.notice", 1, new Job(asked.id(), session.clientId(), now));
  }

  public void deliver(Job job) {
    Place place = places.computeIfAbsent(job.clientId(), one -> new Place());
    if (!place.taken()) {
      if (job.askedAt().plus(LONGEST_WAIT).isBefore(clock.instant())) {
        transaction.execute(status -> table.waiting(job.noticeId())).ifPresent(this::giveUp);
        return;
      }
      throw new NotYet(job.clientId() + " still answers others");
    }
    long began = System.nanoTime();
    try {
      transaction.execute(status -> table.waiting(job.noticeId())).ifPresent(this::tellOrDrop);
    } finally {
      place.freedAfter(Duration.ofNanos(System.nanoTime() - began));
    }
  }

  private void tellOrDrop(Waiting notice) {
    if (notice.open()) {
      tell(notice);
    } else {
      close(notice, State.NEEDLESS);
    }
  }

  private void giveUp(Waiting notice) {
    close(notice, notice.open() ? State.UNHEARD : State.NEEDLESS);
    LOG.warn("Notice {} found no place at {} in time", notice.id(), notice.clientId());
  }

  private void close(Waiting notice, State state) {
    transaction.executeWithoutResult(started -> table.close(notice.id(), state));
    counted(notice.reason().kind(), state).increment();
  }

  private void tell(Waiting notice) {
    int tries = notice.tries() + 1;
    int status;
    try {
      URI address =
          NotifyAddress.below(notice.notifyPrefix(), notice.notifyUri())
              .orElseThrow(() -> new NotifyCalls.Refused("it is not below the registered address"));
      status = network.getObject().tell(address, notice.reason().kind());
    } catch (NotifyCalls.Refused refused) {
      LOG.error(
          "Notice {} for {} is not sent: {}", notice.id(), notice.clientId(), refused.getMessage());
      finish(notice, State.REFUSED, tries, null);
      return;
    } catch (NotifyCalls.Unheard unheard) {
      unheard(notice, tries, null, unheard.getMessage());
      return;
    }
    switch (status) {
      case 200, 204 -> finish(notice, State.TOLD, tries, status);
      case 404 -> finish(notice, State.UNKNOWN, tries, status);
      default -> unheard(notice, tries, status, "it answered " + status);
    }
  }

  private void unheard(Waiting notice, int tries, Integer status, String why) {
    boolean isLast = tries >= MOST_TRIES;
    finish(notice, isLast ? State.UNHEARD : State.WAITING, tries, status);
    if (!isLast) {
      throw new NotifyCalls.Unheard(notice.clientId() + " was not reached: " + why);
    }
    LOG.warn("{} did not hear notice {}: {}", notice.clientId(), notice.id(), why);
  }

  private void finish(Waiting notice, State state, int tries, Integer status) {
    transaction.executeWithoutResult(
        started -> {
          Instant now = clock.instant();
          table.save(notice.id(), state, tries, status, now);
          boolean isAbort = notice.reason().kind() == Kind.ABORT_CHARGING;
          if (state == State.UNKNOWN || state == State.TOLD && isAbort) {
            String why = isAbort ? notice.reason().name() : NOT_KNOWN_THERE;
            ends.abort(Map.of(notice.sessionId(), why), now);
          }
        });
    counted(notice.reason().kind(), state).increment();
  }

  private Counter counted(Kind kind, State state) {
    return metrics.counter("cl.notify", "type", kind.name(), "result", state.name());
  }

  private static final class Place {

    private static final Duration QUICK = Duration.ofMillis(100);
    private static final long PATIENCE_MILLIS = 500;

    private final Semaphore free = new Semaphore(AT_ONCE_FOR_ONE);
    private volatile boolean isSlow;

    boolean taken() {
      try {
        boolean isTaken = free.tryAcquire(isSlow ? 0 : PATIENCE_MILLIS, TimeUnit.MILLISECONDS);
        if (!isTaken) {
          isSlow = true;
        }
        return isTaken;
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
        return false;
      }
    }

    void freedAfter(Duration time) {
      isSlow = time.compareTo(QUICK) > 0;
      free.release();
    }
  }
}
