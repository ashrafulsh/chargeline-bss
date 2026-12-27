package dev.chargeline.sandbox.application;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class Messages {

  public record Letter(UUID id, String channel, String to, String subject, String body) {}

  public record Delivered(String reference, Instant at, Letter letter) {}

  public enum Verdict {
    DELIVERED,
    REFUSED,
    AWAY
  }

  public record Answer(Verdict verdict, String reference) {}

  private static final int MOST = 20_000;

  private final SequencedMap<UUID, Delivered> inbox =
      new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Delivered> eldest) {
          return size() > MOST;
        }
      };
  private final Clock clock = Clock.systemUTC();
  private long number;

  public synchronized Answer deliver(Letter letter) {
    if (letter.to().startsWith("refused@")) {
      return new Answer(Verdict.REFUSED, null);
    }
    if (letter.to().startsWith("down@")) {
      return new Answer(Verdict.AWAY, null);
    }
    Delivered delivered =
        inbox.computeIfAbsent(
            letter.id(), id -> new Delivered("demo-" + ++number, clock.instant(), letter));
    return new Answer(Verdict.DELIVERED, delivered.reference());
  }

  public synchronized List<Delivered> newestFirst(int size) {
    return inbox.sequencedValues().reversed().stream().limit(size).toList();
  }

  public synchronized int total() {
    return inbox.size();
  }
}
