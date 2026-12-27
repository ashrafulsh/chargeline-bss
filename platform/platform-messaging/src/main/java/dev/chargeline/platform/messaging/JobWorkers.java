package dev.chargeline.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.SmartLifecycle;

final class JobWorkers implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(JobWorkers.class);

  private final List<SimpleMessageListenerContainer> containers;

  JobWorkers(List<JobWorker> workers, EventWork work, ConnectionFactory rabbit, Traces traces) {
    this.containers =
        workers.stream().map(worker -> container(worker, work, rabbit, traces)).toList();
  }

  private static SimpleMessageListenerContainer container(
      JobWorker worker, EventWork work, ConnectionFactory rabbit, Traces traces) {
    String queue = worker.queue().name();
    SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(rabbit);
    container.setQueueNames(queue);
    container.setPrefetchCount(worker.prefetch());
    container.setConcurrentConsumers(worker.atOnce());
    container.setAcknowledgeMode(AcknowledgeMode.AUTO);
    container.setMissingQueuesFatal(false);
    container.setErrorHandler(known -> {});
    container.setMessageListener(
        message -> {
          String id = message.getMessageProperties().getMessageId();
          traces.handling(
              RabbitBroker.DESTINATION,
              queue,
              queue,
              Collections.singletonList(message.getMessageProperties().getHeader(Traces.HEADER)),
              () ->
                  work.process(
                      worker, Envelope.read(new String(message.getBody(), StandardCharsets.UTF_8))),
              failure -> {
                if (failure instanceof MessageRefused) {
                  LOG.error("{} refuses job {}: {}", queue, id, failure.getMessage());
                  throw new AmqpRejectAndDontRequeueException(failure.getMessage());
                }
                if (!(failure instanceof NotYet)) {
                  LOG.warn("{} failed on job {}", queue, id, failure);
                }
                throw failure;
              });
        });
    container.afterPropertiesSet();
    return container;
  }

  @Override
  public void start() {
    containers.forEach(SimpleMessageListenerContainer::start);
  }

  @Override
  public void stop() {
    containers.forEach(SimpleMessageListenerContainer::stop);
  }

  @Override
  public boolean isRunning() {
    return containers.stream().anyMatch(SimpleMessageListenerContainer::isRunning);
  }
}
