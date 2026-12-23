package dev.chargeline.platform.core;

import java.util.Optional;
import java.util.UUID;

public final class TenantContext {

  private static final ScopedValue<UUID> TENANT = ScopedValue.newInstance();

  private TenantContext() {}

  public static <T, X extends Throwable> T call(
      UUID tenant, ScopedValue.CallableOp<? extends T, X> work) throws X {
    return ScopedValue.where(TENANT, tenant).call(work);
  }

  public static Optional<UUID> current() {
    return TENANT.isBound() ? Optional.of(TENANT.get()) : Optional.empty();
  }

  public static UUID require() {
    return current().orElseThrow(() -> new IllegalStateException("no tenant is set"));
  }
}
