package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("demo")
@Configuration(proxyBeanMethods = false)
class TestClock {

  private static final Duration FARTHEST = Duration.ofDays(3660);

  record Setting(Duration ahead) {}

  record Reading(Instant now, Duration ahead) {}

  static final class Movable extends Clock {

    private final Clock real;
    private volatile Duration ahead = Duration.ZERO;

    private Movable(Clock real) {
      this.real = real;
    }

    @Override
    public ZoneId getZone() {
      return real.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.offset(real.withZone(zone), ahead);
    }

    @Override
    public Instant instant() {
      return real.instant().plus(ahead);
    }
  }

  @Bean
  Movable demoClock() {
    return new Movable(Clock.systemUTC());
  }

  @Profile("demo")
  @RestController
  @TenantSource(value = Kind.SERVICE_PATH, role = "svc-commerce")
  @RequestMapping("/internal/{tenantId}/test-clock")
  static class Controller {

    private final Movable clock;

    Controller(Movable clock) {
      this.clock = clock;
    }

    @GetMapping
    Reading read() {
      return new Reading(clock.instant(), clock.ahead);
    }

    @PutMapping
    Reading move(@RequestBody Setting setting) {
      if (setting.ahead() == null || setting.ahead().abs().compareTo(FARTHEST) > 0) {
        throw Problems.refusal(
            HttpStatus.BAD_REQUEST, "clock-invalid", "Give a time of at most ten years.");
      }
      clock.ahead = setting.ahead();
      return read();
    }
  }
}
