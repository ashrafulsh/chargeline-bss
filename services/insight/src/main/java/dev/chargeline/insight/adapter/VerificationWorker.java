package dev.chargeline.insight.adapter;

import dev.chargeline.insight.application.Verifications;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class VerificationWorker implements JobWorker {

  private record Task(UUID id) {}

  private final Verifications verifications;

  VerificationWorker(Verifications verifications) {
    this.verifications = verifications;
  }

  @Override
  public JobQueue queue() {
    return Verifications.QUEUE;
  }

  @Override
  public void handle(Envelope job) {
    verifications.run(job.as(Task.class).id());
  }
}
