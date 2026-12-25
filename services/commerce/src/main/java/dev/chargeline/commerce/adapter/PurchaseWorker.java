package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.PrepaidTasks;
import dev.chargeline.commerce.application.TaskFlow;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.JobWorker;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class PurchaseWorker implements JobWorker {

  private static final int AT_ONCE = 4;

  private final PrepaidTasks tasks;

  PurchaseWorker(PrepaidTasks tasks) {
    this.tasks = tasks;
  }

  @Override
  public JobQueue queue() {
    return TaskFlow.PURCHASES;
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
    TaskFlow.Job wanted = job.as(TaskFlow.Job.class);
    tasks.work(wanted.taskId(), wanted.compensation());
  }
}
