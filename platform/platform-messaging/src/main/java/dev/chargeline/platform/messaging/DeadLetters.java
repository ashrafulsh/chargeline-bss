package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.DeadLetterTopics.Open;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.KafkaException;

final class DeadLetters {

  record Page(List<DeadLetter> items, boolean more) {}

  enum Outcome {
    DONE,
    UNKNOWN,
    STILL_FAILS
  }

  private record Origin(String topic, EventConsumer consumer) {}

  private static final Comparator<DeadLetter> NEWEST_FIRST =
      Comparator.comparing(
              DeadLetter::failedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
          .reversed();

  private final DeadLetterTopics topics;
  private final DeadLetterQueues queues;
  private final EventWork work;
  private final Audit audit;
  private final Map<String, Origin> origins = new LinkedHashMap<>();
  private final Map<String, JobQueue> jobs;

  DeadLetters(
      DeadLetterTopics topics,
      DeadLetterQueues queues,
      EventWork work,
      Audit audit,
      List<EventConsumer> consumers,
      List<JobQueue> jobs) {
    this.topics = topics;
    this.queues = queues;
    this.work = work;
    this.audit = audit;
    this.jobs = jobs.stream().collect(Collectors.toMap(JobQueue::name, queue -> queue));
    for (EventConsumer consumer : consumers) {
      if (!consumer.strict()) {
        consumer
            .topics()
            .forEach(
                topic ->
                    origins.put(
                        DeadLetterTopics.name(topic, consumer.name()),
                        new Origin(topic, consumer)));
      }
    }
  }

  Page ofEvents(int size) {
    List<Open> open = topics.open(origins.keySet());
    List<Open> newest =
        open.stream()
            .sorted(Comparator.comparingLong(Open::keptAt).reversed())
            .limit(size)
            .toList();
    return new Page(
        topics.read(newest).stream().map(this::shown).sorted(NEWEST_FIRST).toList(),
        open.size() > size);
  }

  Page ofJobs(int size) {
    List<DeadLetter> letters =
        jobs.values().stream()
            .map(queues::pending)
            .flatMap(Collection::stream)
            .sorted(NEWEST_FIRST)
            .toList();
    return new Page(letters.stream().limit(size).toList(), letters.size() > size);
  }

  Outcome replay(String id, String reason) {
    Change change = Change.of("dead-letter.replay", "message", id).because(reason);
    String[] parts = id.split(":", 3);
    if (parts.length == 3 && "kafka".equals(parts[0]) && origins.containsKey(parts[1])) {
      return replayEvent(parts[1], parts[2], change);
    }
    if (parts.length == 3 && "rabbit".equals(parts[0]) && jobs.containsKey(parts[1])) {
      return queues.replay(jobs.get(parts[1]), parts[2], job -> readAndRecord(job, change))
          ? Outcome.DONE
          : Outcome.UNKNOWN;
    }
    return Outcome.UNKNOWN;
  }

  private Outcome replayEvent(String topic, String key, Change change) {
    List<Open> waiting =
        topics.open(List.of(topic)).stream().filter(letter -> letter.key().equals(key)).toList();
    Optional<ConsumerRecord<String, String>> letter = topics.read(waiting).stream().findFirst();
    if (letter.isEmpty()) {
      return Outcome.UNKNOWN;
    }
    Optional<Envelope> event = readAndRecord(letter.get().value(), change);
    if (event.isEmpty()) {
      return Outcome.STILL_FAILS;
    }
    try {
      work.process(origins.get(topic).consumer(), event.get().tenantId(), List.of(event.get()));
    } catch (RuntimeException failure) {
      if (work.isOutage(failure)) {
        throw failure;
      }
      DeadLetterTopics.LOG.warn("dead letter {} fails again", letter.get().key(), failure);
      return Outcome.STILL_FAILS;
    }
    if (!topics.settle(topic, key)) {
      throw new KafkaException("the event was handled, but its dead letter cannot be removed now");
    }
    return Outcome.DONE;
  }

  private Optional<Envelope> readAndRecord(String text, Change change) {
    Envelope message;
    try {
      message = Envelope.read(text);
    } catch (MessageRefused unreadable) {
      return Optional.empty();
    }
    if (work.knows(message.tenantId())) {
      TenantContext.call(
          message.tenantId(),
          () -> {
            audit.recordAlone(change);
            return null;
          });
    }
    return Optional.of(message);
  }

  private DeadLetter shown(ConsumerRecord<String, String> letter) {
    Origin origin = origins.get(letter.topic());
    Map<String, String> headers = DeadLetterTopics.headers(letter);
    return DeadLetter.of(
        "kafka:" + letter.topic() + ":" + letter.key(),
        origin.topic(),
        origin.consumer().name(),
        Instant.parse(headers.get(DeadLetterTopics.FAILED_AT)),
        Integer.valueOf(headers.get(DeadLetterTopics.TRIES)),
        headers.get(DeadLetterTopics.REASON),
        letter.value());
  }
}
