package dev.chargeline.platform.messaging;

import java.util.UUID;

final class TenantUnknown extends RuntimeException {

  private static final long serialVersionUID = 1L;

  TenantUnknown(UUID tenant) {
    super("No operator " + tenant + " in this installation");
  }
}
