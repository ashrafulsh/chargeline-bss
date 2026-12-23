package dev.chargeline.platform.messaging;

import java.time.Duration;
import java.util.Optional;

public record EventTopic(String name, Optional<Duration> retention) {

  public static EventTopic kept(String name, Duration retention) {
    return new EventTopic(name, Optional.of(retention));
  }

  public static EventTopic compacted(String name) {
    return new EventTopic(name, Optional.empty());
  }
}
