package dev.chargeline.platform.messaging;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class Sends {

  private final Map<Long, CompletableFuture<Boolean>> started = new LinkedHashMap<>();

  void add(long row, CompletableFuture<Boolean> accepted) {
    started.put(row, accepted);
  }

  Set<Long> accepted(Duration patience) {
    long deadline = System.nanoTime() + patience.toNanos();
    Set<Long> accepted = new HashSet<>();
    started.forEach(
        (row, answer) -> {
          if (isAccepted(answer, deadline - System.nanoTime())) {
            accepted.add(row);
          }
        });
    return accepted;
  }

  private static boolean isAccepted(CompletableFuture<Boolean> answer, long nanos) {
    try {
      return answer.get(Math.max(nanos, 0), TimeUnit.NANOSECONDS);
    } catch (ExecutionException | TimeoutException notAccepted) {
      return false;
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
