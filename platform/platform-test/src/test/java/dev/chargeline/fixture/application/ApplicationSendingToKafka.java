package dev.chargeline.fixture.application;

import org.springframework.kafka.core.KafkaTemplate;

public final class ApplicationSendingToKafka {

  private final KafkaTemplate<String, String> kafka;

  public ApplicationSendingToKafka(KafkaTemplate<String, String> kafka) {
    this.kafka = kafka;
  }

  public void send(String text) {
    kafka.send("topic", text);
  }
}
