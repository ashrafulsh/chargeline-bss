package dev.chargeline.sandbox.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class Notifications {

  public record Heard(Instant at, String client, String type) {}

  private static final int MOST = 1000;
  private static final int LONGEST = 100;
  private static final String SLOW = "netsim-slow";
  private static final String GONE = "netsim-gone";

  private final Deque<Heard> heard = new ArrayDeque<>();
  private final Clock clock = Clock.systemUTC();
  private final Duration slowness;

  Notifications(@Value("${chargeline.sandbox.slowness}") Duration slowness) {
    this.slowness = slowness;
  }

  public boolean hear(String client, String type) {
    synchronized (heard) {
      if (heard.size() == MOST) {
        heard.removeLast();
      }
      heard.addFirst(new Heard(clock.instant(), shortened(client), shortened(type)));
    }
    if (client.equals(SLOW)) {
      pause();
    }
    return !client.equals(GONE);
  }

  public List<Heard> newestFirst() {
    synchronized (heard) {
      return List.copyOf(heard);
    }
  }

  private void pause() {
    try {
      Thread.sleep(slowness);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private static String shortened(String text) {
    return text.length() <= LONGEST ? text : text.substring(0, LONGEST);
  }
}
