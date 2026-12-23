package dev.chargeline.spike;

import java.util.UUID;
import org.springframework.core.task.TaskDecorator;

final class TenantTaskDecorator implements TaskDecorator {

  static final ScopedValue<UUID> TENANT = ScopedValue.newInstance();

  @Override
  public Runnable decorate(Runnable task) {
    UUID tenantId = TENANT.get();
    return () -> ScopedValue.where(TENANT, tenantId).run(task);
  }
}
