package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.KafkaException;

class DeadLettersTest {

  private static final String TOPIC = "facts.recorder.dlt";

  @Test
  void aLetterThatCannotBeRemovedIsNotCalledDone() {
    DeadLetterTopics topics = mock();
    DeadLetters letters =
        new DeadLetters(topics, mock(), mock(), mock(), List.of(recorder()), List.of());
    ConsumerRecord<String, String> letter =
        new ConsumerRecord<>(
            TOPIC,
            0,
            1,
            "k",
            """
            {"id":"01a2a3f0-5370-7f68-9e73-69e69a498047","type":"fact.noted","schemaVersion":1,
             "tenantId":"01a2a3f0-5370-7f68-9e73-69e69a498048","key":"k","data":{}}""");
    when(topics.open(any())).thenReturn(List.of(DeadLetterTopics.Open.of(letter)));
    when(topics.read(any())).thenReturn(List.of(letter));
    when(topics.settle(TOPIC, "k")).thenReturn(false);

    assertThatThrownBy(() -> letters.replay("kafka:" + TOPIC + ":k", "because"))
        .isInstanceOf(KafkaException.class);
  }

  private static EventConsumer recorder() {
    return new EventConsumer() {
      @Override
      public String name() {
        return "recorder";
      }

      @Override
      public List<String> topics() {
        return List.of("facts");
      }

      @Override
      public void handle(List<Envelope> events) {}
    };
  }
}
