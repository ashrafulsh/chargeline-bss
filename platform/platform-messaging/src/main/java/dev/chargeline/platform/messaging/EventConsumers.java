package dev.chargeline.platform.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.BatchAcknowledgingConsumerAwareMessageListener;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

final class EventConsumers implements SmartLifecycle {

  private static final Duration BETWEEN_POLLS = Duration.ofMillis(250);

  private final Map<EventConsumer, PollListener> listeners;
  private final List<KafkaMessageListenerContainer<String, String>> containers;
  private final TaskScheduler scheduler;

  EventConsumers(
      String service,
      List<EventConsumer> consumers,
      EventWork work,
      DeadLetterTopics dead,
      MessagingSettings settings,
      ConsumerFactory<String, String> kafka,
      TaskScheduler scheduler,
      Traces traces) {
    this.scheduler = scheduler;
    this.listeners =
        consumers.stream()
            .collect(
                Collectors.toMap(
                    consumer -> consumer,
                    consumer ->
                        new PollListener(
                            consumer,
                            work,
                            dead,
                            settings.retries(),
                            settings.strictRetry(),
                            traces)));
    this.containers =
        consumers.stream()
            .map(consumer -> container(service, consumer, listeners.get(consumer), kafka))
            .toList();
  }

  Map<EventConsumer, PollListener> listeners() {
    return listeners;
  }

  static String group(String service, EventConsumer consumer) {
    return service + "." + consumer.name();
  }

  private KafkaMessageListenerContainer<String, String> container(
      String service,
      EventConsumer consumer,
      PollListener listener,
      ConsumerFactory<String, String> kafka) {
    ContainerProperties properties =
        new ContainerProperties(consumer.topics().toArray(String[]::new));
    properties.setGroupId(group(service, consumer));
    properties.setAckMode(ContainerProperties.AckMode.MANUAL);
    properties.setPollTimeout(BETWEEN_POLLS.toMillis());
    properties.setMissingTopicsFatal(false);
    properties.setConsumerRebalanceListener(
        new ConsumerAwareRebalanceListener() {
          @Override
          public void onPartitionsRevokedBeforeCommit(
              Consumer<?, ?> client, Collection<TopicPartition> partitions) {
            listener.forget(partitions);
          }
        });
    KafkaMessageListenerContainer<String, String> container =
        new KafkaMessageListenerContainer<>(kafka, properties);
    container.setBeanName(consumer.name());
    container.setCommonErrorHandler(
        new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS)));
    container.setupMessageListener(
        (BatchAcknowledgingConsumerAwareMessageListener<String, String>)
            (records, acknowledgment, client) ->
                listener.handle(
                    records,
                    client,
                    (partition, delay) -> {
                      container.pausePartition(partition);
                      scheduler.schedule(
                          () -> container.resumePartition(partition), Instant.now().plus(delay));
                    }));
    return container;
  }

  @Override
  public void start() {
    containers.forEach(KafkaMessageListenerContainer::start);
  }

  @Override
  public void stop() {
    containers.forEach(KafkaMessageListenerContainer::stop);
  }

  @Override
  public boolean isRunning() {
    return containers.stream().anyMatch(KafkaMessageListenerContainer::isRunning);
  }
}
