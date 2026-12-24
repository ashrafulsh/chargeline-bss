package dev.chargeline.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

final class RabbitBroker implements Broker {

  static final String DESTINATION = "rabbit";

  private static final Logger LOG = LoggerFactory.getLogger(RabbitBroker.class);
  private static final Duration PATIENCE = Duration.ofSeconds(8);

  private final RabbitTemplate rabbit;
  private final AmqpAdmin admin;
  private final Traces traces;

  RabbitBroker(RabbitTemplate rabbit, AmqpAdmin admin, Traces traces) {
    this.rabbit = rabbit;
    this.admin = admin;
    this.traces = traces;
  }

  @Override
  public String destination() {
    return DESTINATION;
  }

  @Override
  public Set<Long> send(List<Row> rows) {
    return traces.sending(DESTINATION, rows, this::sendAll);
  }

  private Set<Long> sendAll(List<Row> rows) {
    Sends sends = new Sends();
    try {
      for (Row row : rows) {
        CorrelationData receipt = new CorrelationData(row.eventId().toString());
        rabbit.send(
            "",
            row.target(),
            MessageBuilder.withBody(row.body().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(row.eventId().toString())
                .setHeaderIfAbsent(Traces.HEADER, row.traceparent())
                .build(),
            receipt);
        sends.add(
            row.id(),
            receipt
                .getFuture()
                .thenApply(confirm -> confirm.ack() && receipt.getReturned() == null));
      }
    } catch (AmqpException away) {
      LOG.warn("RabbitMQ takes no jobs: {}", away.getClass().getSimpleName());
    }
    return sends.accepted(PATIENCE);
  }

  @Override
  public void repair() {
    try {
      admin.initialize();
    } catch (AmqpException away) {
      LOG.warn("the queues cannot be checked: {}", away.getClass().getSimpleName());
    }
  }
}
