package dev.chargeline.platform.messaging;

import java.util.List;

public interface EventConsumer {

  String name();

  List<String> topics();

  default boolean strict() {
    return false;
  }

  void handle(List<Envelope> events);
}
