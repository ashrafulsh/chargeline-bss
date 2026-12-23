package dev.chargeline.platform.messaging;

public interface JobWorker {

  JobQueue queue();

  default int prefetch() {
    return 5;
  }

  void handle(Envelope job);
}
