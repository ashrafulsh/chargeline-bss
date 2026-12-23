package dev.chargeline.insight.adapter;

import dev.chargeline.insight.application.Anchors;
import dev.chargeline.insight.application.Verifications;
import dev.chargeline.platform.messaging.JobQueue;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.scheduling.TaskScheduler;

@Configuration(proxyBeanMethods = false)
class InsightConfiguration {

  @Bean
  JobQueue verificationQueue() {
    return Verifications.QUEUE;
  }

  @Bean
  Converter<String, LocalDate> emptyDayIsNoDay() {
    return LocalDate::parse;
  }

  @Bean
  ApplicationRunner hourlyAnchors(
      Anchors anchors,
      MeterRegistry metrics,
      @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    Counter failures = metrics.counter("cl.audit.anchor.failures");
    Runnable write =
        () -> {
          try {
            anchors.write();
          } catch (RuntimeException failed) {
            failures.increment();
            throw failed;
          }
        };
    return started -> scheduler.scheduleWithFixedDelay(write, Duration.ofHours(1));
  }
}
