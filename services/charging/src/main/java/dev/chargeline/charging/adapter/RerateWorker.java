package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Reratings;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class RerateWorker implements JobWorker {

  private final Reratings reratings;

  RerateWorker(Reratings reratings) {
    this.reratings = reratings;
  }

  @Override
  public JobQueue queue() {
    return Reratings.QUEUE;
  }

  @Override
  public int prefetch() {
    return 1;
  }

  @Override
  public void handle(Envelope job) {
    reratings.work(job.as(Reratings.Job.class).jobId());
  }
}
