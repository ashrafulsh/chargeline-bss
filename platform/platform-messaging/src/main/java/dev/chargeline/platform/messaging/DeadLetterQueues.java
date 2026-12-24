package dev.chargeline.platform.messaging;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Delivery;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

final class DeadLetterQueues {

  private static final int AT_ONCE = 1000;
  private static final int ROUND = 100;
  private static final int ENOUGH_BYTES = 16 * 1024 * 1024;

  private interface Reading<T> {
    T of(Channel channel, List<Delivery> letters) throws IOException;
  }

  private static final Duration PATIENCE = Duration.ofSeconds(3);

  private final RabbitTemplate rabbit;
  private final RabbitBroker broker;

  DeadLetterQueues(RabbitTemplate rabbit, RabbitBroker broker) {
    this.rabbit = rabbit;
    this.broker = broker;
  }

  synchronized List<DeadLetter> pending(JobQueue queue) {
    return reading(
        queue, (channel, letters) -> letters.stream().map(letter -> shown(queue, letter)).toList());
  }

  synchronized boolean replay(JobQueue queue, String id, Consumer<String> before) {
    return reading(
        queue,
        (channel, letters) -> {
          for (Delivery letter : letters) {
            if (id.equals(letter.getProperties().getMessageId())) {
              before.accept(textOf(letter));
              sendAgain(queue, letter);
              channel.basicAck(letter.getEnvelope().getDeliveryTag(), false);
              letters.remove(letter);
              return true;
            }
          }
          return false;
        });
  }

  private void sendAgain(JobQueue queue, Delivery letter) {
    Broker.Row job =
        new Broker.Row(
            0,
            UUID.fromString(letter.getProperties().getMessageId()),
            queue.name(),
            null,
            null,
            textOf(letter),
            null);
    if (broker.send(List.of(job)).isEmpty()) {
      throw new AmqpTimeoutException("the job was not taken back");
    }
  }

  private <T> T reading(JobQueue queue, Reading<T> reading) {
    return rabbit.execute(
        channel -> {
          int expected = Math.min(waiting(channel, queue), AT_ONCE);
          if (expected == 0) {
            return reading.of(channel, List.of());
          }
          List<Delivery> letters = new ArrayList<>(expected);
          try {
            take(channel, queue, expected, letters);
            return reading.of(channel, letters);
          } finally {
            giveBack(channel, queue, letters.size());
          }
        });
  }

  private static int waiting(Channel channel, JobQueue queue) throws IOException {
    return channel.queueDeclarePassive(queue.deadLetters()).getMessageCount();
  }

  private static void giveBack(Channel channel, JobQueue queue, int letters)
      throws IOException, InterruptedException {
    int all = waiting(channel, queue) + letters;
    channel.basicNack(0, true, true);
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    while (waiting(channel, queue) < all && deadline - System.nanoTime() > 0) {
      Thread.sleep(1);
    }
  }

  private static void take(Channel channel, JobQueue queue, int expected, List<Delivery> letters)
      throws IOException, InterruptedException {
    int bytes = 0;
    while (letters.size() < expected && bytes < ENOUGH_BYTES) {
      List<Delivery> next = next(channel, queue, Math.min(ROUND, expected - letters.size()));
      if (next.isEmpty()) {
        break;
      }
      letters.addAll(next);
      bytes += next.stream().mapToInt(letter -> letter.getBody().length).sum();
    }
  }

  private static List<Delivery> next(Channel channel, JobQueue queue, int expected)
      throws IOException, InterruptedException {
    BlockingQueue<Delivery> arrived = new LinkedBlockingQueue<>();
    channel.basicQos(expected);
    String consumer =
        channel.basicConsume(
            queue.deadLetters(), false, (tag, letter) -> arrived.add(letter), tag -> {});
    List<Delivery> letters = new ArrayList<>(expected);
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    while (letters.size() < expected) {
      Delivery letter = arrived.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
      if (letter == null) {
        break;
      }
      letters.add(letter);
    }
    channel.basicCancel(consumer);
    return letters;
  }

  private static DeadLetter shown(JobQueue queue, Delivery letter) {
    Map<?, ?> death = lastDeath(letter);
    return DeadLetter.of(
        "rabbit:" + queue.name() + ":" + letter.getProperties().getMessageId(),
        queue.name(),
        null,
        death.get("time") instanceof Date time ? time.toInstant() : null,
        "delivery_limit".equals(String.valueOf(death.get("reason")))
            ? queue.deliveryLimit() + 1
            : null,
        death.isEmpty() ? "unknown" : String.valueOf(death.get("reason")),
        textOf(letter));
  }

  private static Map<?, ?> lastDeath(Delivery letter) {
    Map<String, Object> headers = letter.getProperties().getHeaders();
    return headers != null
            && headers.get("x-death") instanceof List<?> deaths
            && !deaths.isEmpty()
            && deaths.getFirst() instanceof Map<?, ?> last
        ? last
        : Map.of();
  }

  private static String textOf(Delivery letter) {
    return new String(letter.getBody(), StandardCharsets.UTF_8);
  }
}
