package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.MessageChannel;
import java.util.UUID;

public interface MessageSink {

  record Letter(UUID id, MessageChannel channel, String to, String subject, String body) {

    @Override
    public String toString() {
      return "Letter " + id;
    }
  }

  final class Refused extends RuntimeException {
    public Refused(String message) {
      super(message);
    }
  }

  final class Unheard extends RuntimeException {
    public Unheard(String message, Throwable cause) {
      super(message, cause);
    }
  }

  String send(Letter letter);
}
