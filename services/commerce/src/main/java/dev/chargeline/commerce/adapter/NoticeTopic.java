package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.NoticeBoard;
import dev.chargeline.commerce.domain.Notice;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.NONE)
class NoticeTopic {

  static final String NAME = "commerce.notice.v0";

  private static final Logger LOG = LoggerFactory.getLogger(NoticeTopic.class);

  private final NoticeBoard board;
  private final KafkaTemplate<String, String> kafka;
  private final KafkaAdmin admin;

  NoticeTopic(NoticeBoard board, KafkaTemplate<String, String> kafka, KafkaAdmin admin) {
    this.board = board;
    this.kafka = kafka;
    this.admin = admin;
  }

  @Scheduled(fixedDelay = 1000)
  void publishWaiting() throws InterruptedException {
    try {
      CompletableFuture.allOf(
              board.waiting().stream().map(this::send).toArray(CompletableFuture[]::new))
          .get();
    } catch (ExecutionException | KafkaException outage) {
      LOG.warn("notices wait for the broker: {}", outage.getMessage());
      makeTopicAgain();
    }
  }

  private CompletableFuture<?> send(Notice notice) {
    return kafka.send(new ProducerRecord<>(NAME, notice.id().toString(), notice.body()));
  }

  @KafkaListener(topics = NAME)
  void deliver(ConsumerRecord<String, String> message) {
    board.markDelivered(UUID.fromString(message.key()));
  }

  private void makeTopicAgain() {
    try {
      admin.initialize();
    } catch (IllegalStateException brokerAway) {
      LOG.warn("the topic cannot be checked: {}", brokerAway.getMessage());
    }
  }
}
