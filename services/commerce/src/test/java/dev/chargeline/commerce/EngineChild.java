package dev.chargeline.commerce;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

final class EngineChild {

  static final String NOW = "chargeline.test.now";

  static class Time {

    @Bean
    @Primary
    Clock fixedClock() {
      return Clock.fixed(Instant.parse(System.getenv(NOW)), ZoneOffset.UTC);
    }
  }

  private EngineChild() {}

  public static void main(String[] arguments) {
    SpringApplication.run(new Class<?>[] {CommerceApplication.class, Time.class}, arguments);
  }
}
