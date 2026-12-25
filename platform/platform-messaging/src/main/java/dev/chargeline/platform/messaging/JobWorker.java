package dev.chargeline.platform.messaging;

public interface JobWorker {

  JobQueue queue();

  default int prefetch() {
    return 5;
  }

  default int atOnce() {
    return 1;
  }

  void handle(Envelope job);
}
