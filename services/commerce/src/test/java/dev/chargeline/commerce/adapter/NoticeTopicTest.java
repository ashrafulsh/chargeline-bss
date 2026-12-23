package dev.chargeline.commerce.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.chargeline.commerce.application.NoticeBoard;
import dev.chargeline.commerce.domain.Notice;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class NoticeTopicTest {

  private static final int WAITING = 50;

  private final NoticeBoard board = mock();
  private final KafkaTemplate<String, String> kafka = mock();
  private final NoticeTopic topic = new NoticeTopic(board, kafka, mock(KafkaAdmin.class));

  @Test
  void sendsAllWaitingNoticesBeforeItWaitsForTheBroker() {
    List<CompletableFuture<SendResult<String, String>>> sent = new ArrayList<>();
    when(board.waiting())
        .thenReturn(
            Stream.generate(() -> Notice.write("text", Instant.EPOCH)).limit(WAITING).toList());
    when(kafka.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
        .thenAnswer(
            call -> {
              sent.add(new CompletableFuture<>());
              if (sent.size() == WAITING) {
                sent.forEach(answer -> answer.complete(null));
              }
              return sent.getLast();
            });

    assertTimeoutPreemptively(Duration.ofSeconds(5), topic::publishWaiting);

    assertThat(sent).hasSize(WAITING);
  }
}
