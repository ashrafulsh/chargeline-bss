package dev.chargeline.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;

final class KafkaBroker implements Broker {

  static final String DESTINATION = "kafka";

  private static final Logger LOG = LoggerFactory.getLogger(KafkaBroker.class);
  private static final Duration PATIENCE = Duration.ofSeconds(8);

  private final KafkaTemplate<String, String> kafka;
  private final KafkaAdmin admin;
  private final Traces traces;

  KafkaBroker(KafkaTemplate<String, String> kafka, KafkaAdmin admin, Traces traces) {
    this.kafka = kafka;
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
        ProducerRecord<String, String> event =
            new ProducerRecord<>(row.target(), row.partition(), row.key(), row.body());
        if (row.traceparent() != null) {
          event.headers().add(Traces.HEADER, row.traceparent().getBytes(StandardCharsets.US_ASCII));
        }
        sends.add(row.id(), kafka.send(event).thenApply(stored -> true));
      }
    } catch (KafkaException away) {
      LOG.warn("Kafka takes no events: {}", away.getClass().getSimpleName());
    }
    return sends.accepted(PATIENCE);
  }

  @Override
  public void repair() {
    try {
      admin.initialize();
    } catch (IllegalStateException away) {
      LOG.warn("the topics cannot be checked: {}", away.getMessage());
    }
  }
}
