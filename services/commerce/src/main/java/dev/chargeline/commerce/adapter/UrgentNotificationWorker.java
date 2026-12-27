package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.JobQueue;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty("chargeline.notifications.enabled")
@TenantSource(Kind.MESSAGE)
class UrgentNotificationWorker extends NotificationWorker {

  UrgentNotificationWorker(Notifications notifications) {
    super(notifications);
  }

  @Override
  public JobQueue queue() {
    return Notifications.URGENT_QUEUE;
  }
}
