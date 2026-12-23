package dev.chargeline.platform.messaging;

import java.time.Duration;

public record JobQueue(String name, Duration firstRetry, Duration longestRetry, int deliveryLimit) {

  String deadLetters() {
    return name + ".dlq";
  }
}
