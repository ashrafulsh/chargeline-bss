package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Binding.DestinationType;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

class RabbitIT extends MessagingTest {

  private static final String DEAD = WORK.name() + ".dlq";

  @Autowired private AmqpAdmin rabbit;
  @Autowired private RabbitTemplate template;

  @Test
  void aJobThatFailsTwiceIsTriedAgainAfterTheDelay() {
    String key = freshKey();
    UUID job = enqueue(WORK, List.of(message(key, 7, 2))).getFirst();

    await().atMost(PATIENCE).until(() -> !effects.numbers(WORK.name(), key).isEmpty());

    assertThat(effects.numbers(WORK.name(), key)).containsExactly(7);
    List<Instant> tries = effects.tries(job);
    assertThat(tries).hasSize(3);
    assertThat(Duration.between(tries.get(0), tries.get(1)))
        .isGreaterThanOrEqualTo(WORK.firstRetry());
    assertThat(Duration.between(tries.get(1), tries.get(2)))
        .isGreaterThanOrEqualTo(WORK.firstRetry());
  }

  @Test
  void aDeadLetterIsKeptWhileItsQueueIsAway() {
    Binding binding =
        new Binding(DEAD, DestinationType.QUEUE, Topology.DEAD_LETTER_EXCHANGE, DEAD, null);
    long before = dead();
    rabbit.removeBinding(binding);
    UUID job = enqueue(WORK, List.of(message(freshKey(), 1, 100))).getFirst();

    await().atMost(PATIENCE).until(() -> effects.tries(job).size() > WORK.deliveryLimit());
    await().during(Duration.ofSeconds(2)).atMost(PATIENCE).until(() -> dead() == before);
    rabbit.declareBinding(binding);

    await().atMost(Duration.ofSeconds(40)).until(() -> dead() == before + 1);
  }

  @Test
  void aDeadLetterIsFoundEveryTimeItIsLookedFor() {
    rabbit.purgeQueue(DEAD);
    keep(3, "x");
    DeadLetterQueues queues = new DeadLetterQueues(template, null);

    assertThat(IntStream.range(0, 200).map(look -> queues.pending(WORK).size())).containsOnly(3);
    rabbit.purgeQueue(DEAD);
  }

  @Test
  void ofManyLargeDeadLettersOnlyAPartIsLookedAt() {
    rabbit.purgeQueue(DEAD);
    keep(200, "x".repeat(200 * 1024));

    List<DeadLetter> large = new DeadLetterQueues(template, null).pending(WORK);

    assertThat(large).hasSizeBetween(25, 160);
    await().atMost(PATIENCE).until(() -> dead() == 200);
    rabbit.purgeQueue(DEAD);
  }

  @Test
  void ofManySmallDeadLettersAThousandAreLookedAt() {
    rabbit.purgeQueue(DEAD);
    keep(1010, "x");

    List<DeadLetter> small = new DeadLetterQueues(template, null).pending(WORK);

    assertThat(small).extracting(DeadLetter::id).doesNotHaveDuplicates().hasSize(1000);
    await().atMost(PATIENCE).until(() -> dead() == 1010);
    rabbit.purgeQueue(DEAD);
  }

  private void keep(int letters, String text) {
    for (int number = 0; number < letters; number++) {
      template.send(
          DEAD,
          MessageBuilder.withBody(text.getBytes(StandardCharsets.UTF_8))
              .setMessageId(freshKey())
              .build());
    }
    await().atMost(PATIENCE).until(() -> dead() == letters);
  }

  private long dead() {
    return rabbit.getQueueInfo(DEAD).getMessageCount();
  }
}
