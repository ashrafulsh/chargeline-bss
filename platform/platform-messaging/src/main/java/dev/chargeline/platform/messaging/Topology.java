package dev.chargeline.platform.messaging;

import java.util.List;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.QueueBuilder.Overflow;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

final class Topology {

  static final String DEAD_LETTER_EXCHANGE = "cl.dlx";

  private static final int PARTITIONS = 12;

  private Topology() {}

  static KafkaAdmin.NewTopics topics(
      List<EventTopic> owned, List<EventConsumer> consumers, int replicas) {
    Stream<NewTopic> facts =
        owned.stream()
            .map(
                topic -> {
                  TopicBuilder layout =
                      TopicBuilder.name(topic.name()).partitions(PARTITIONS).replicas(replicas);
                  return topic
                      .retention()
                      .map(
                          kept ->
                              layout
                                  .config(
                                      TopicConfig.CLEANUP_POLICY_CONFIG,
                                      TopicConfig.CLEANUP_POLICY_DELETE)
                                  .config(
                                      TopicConfig.RETENTION_MS_CONFIG,
                                      String.valueOf(kept.toMillis())))
                      .orElseGet(layout::compact)
                      .build();
                });
    Stream<NewTopic> deadLetters =
        consumers.stream()
            .filter(consumer -> !consumer.strict())
            .flatMap(
                consumer ->
                    consumer.topics().stream()
                        .map(topic -> DeadLetterTopics.name(topic, consumer.name())))
            .map(
                name -> TopicBuilder.name(name).partitions(1).replicas(replicas).compact().build());
    return new KafkaAdmin.NewTopics(Stream.concat(facts, deadLetters).toArray(NewTopic[]::new));
  }

  static Declarables queues(List<JobQueue> queues) {
    DirectExchange exchange = new DirectExchange(DEAD_LETTER_EXCHANGE);
    Stream<Declarable> perQueue = queues.stream().flatMap(queue -> declared(queue, exchange));
    return new Declarables(Stream.concat(Stream.of(exchange), perQueue).toArray(Declarable[]::new));
  }

  private static Stream<Declarable> declared(JobQueue queue, DirectExchange exchange) {
    Queue jobs =
        QueueBuilder.durable(queue.name())
            .quorum()
            .deliveryLimit(queue.deliveryLimit())
            .deadLetterExchange(DEAD_LETTER_EXCHANGE)
            .deadLetterRoutingKey(queue.deadLetters())
            .withArgument("x-dead-letter-strategy", "at-least-once")
            .overflow(Overflow.rejectPublish)
            .withArgument("x-delayed-retry-type", "all")
            .withArgument("x-delayed-retry-min", queue.firstRetry().toMillis())
            .withArgument("x-delayed-retry-max", queue.longestRetry().toMillis())
            .build();
    Queue dead = QueueBuilder.durable(queue.deadLetters()).quorum().deliveryLimit(-1).build();
    Binding binding = BindingBuilder.bind(dead).to(exchange).with(queue.deadLetters());
    return Stream.of(jobs, dead, binding);
  }
}
