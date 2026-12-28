package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.application.UsageFiles;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class FileWorker implements JobWorker {

  private final UsageFiles files;

  FileWorker(UsageFiles files) {
    this.files = files;
  }

  @Override
  public JobQueue queue() {
    return UsageFiles.QUEUE;
  }

  @Override
  public int prefetch() {
    return 1;
  }

  @Override
  public void handle(Envelope job) {
    files.work(job.as(UsageFiles.Job.class).fileId());
  }
}
