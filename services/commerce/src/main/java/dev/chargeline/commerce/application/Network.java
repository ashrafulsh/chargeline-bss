package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.NetworkAnswer;
import dev.chargeline.commerce.domain.NetworkCommand;
import java.util.Optional;

public interface Network {

  final class Silent extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public Silent(String message, Throwable cause) {
      super(message, cause);
    }
  }

  Optional<NetworkAnswer> answerTo(String commandId);

  NetworkAnswer send(NetworkCommand command);
}
