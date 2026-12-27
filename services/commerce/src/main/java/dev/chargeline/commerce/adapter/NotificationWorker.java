package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty("chargeline.notifications.enabled")
@TenantSource(Kind.MESSAGE)
class NotificationWorker implements JobWorker {

  private static final int AT_ONCE = 8;

  private final Notifications notifications;

  NotificationWorker(Notifications notifications) {
    this.notifications = notifications;
  }

  @Override
  public JobQueue queue() {
    return Notifications.QUEUE;
  }

  @Override
  public int prefetch() {
    return 1;
  }

  @Override
  public int atOnce() {
    return AT_ONCE;
  }

  @Override
  public void handle(Envelope job) {
    notifications.deliver(job.as(Notifications.Job.class).notificationId());
  }
}
