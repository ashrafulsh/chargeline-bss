package dev.chargeline.commerce.application;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface Charging {

  Set<String> REFUSALS =
      Set.of("wallet.insufficient", "purchase.cancelled", "purchase.not-possible");

  record Purchase(UUID item, UUID account, UUID line, UUID offer) {}

  final class Silent extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public Silent(String message, Throwable cause) {
      super(message, cause);
    }
  }

  Optional<String> refusalOf(Purchase purchase);

  void giveBack(Purchase purchase);
}
