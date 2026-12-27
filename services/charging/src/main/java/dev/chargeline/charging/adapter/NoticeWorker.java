package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Notices;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty({"chargeline.nchf.enabled", "chargeline.notify.enabled"})
@TenantSource(Kind.MESSAGE)
class NoticeWorker implements JobWorker {

  private static final int AT_ONCE = 8;

  private final Notices notices;

  NoticeWorker(Notices notices) {
    this.notices = notices;
  }

  @Override
  public JobQueue queue() {
    return Notices.QUEUE;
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
    notices.deliver(job.as(Notices.Job.class));
  }
}
