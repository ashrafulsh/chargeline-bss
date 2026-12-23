package dev.chargeline.platform.messaging;

import java.time.Duration;
import java.util.List;
import org.springframework.context.SmartLifecycle;

final class Relays implements SmartLifecycle {

  private static final Duration PATIENCE = Duration.ofSeconds(10);

  private final List<Relay> relays;
  private List<Thread> running = List.of();

  Relays(List<Relay> relays) {
    this.relays = relays;
  }

  @Override
  public synchronized void start() {
    if (running.isEmpty()) {
      running =
          relays.stream()
              .map(relay -> Thread.ofPlatform().name("relay").daemon().start(relay))
              .toList();
    }
  }

  @Override
  public synchronized void stop() {
    running.forEach(Thread::interrupt);
    for (Thread thread : running) {
      try {
        thread.join(PATIENCE);
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
      }
    }
    running = List.of();
  }

  @Override
  public synchronized boolean isRunning() {
    return !running.isEmpty();
  }
}
