package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.application.ControlTotals;
import dev.chargeline.mediation.application.Discards;
import dev.chargeline.mediation.application.Intake;
import dev.chargeline.mediation.application.SourceWatch;
import dev.chargeline.mediation.application.Suspense;
import dev.chargeline.mediation.application.UsageFiles;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.JobQueue;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

@Configuration(proxyBeanMethods = false)
class MediationConfiguration {

  private static final Duration TOTALS = Duration.ofMinutes(15);

  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> aRefusedUploadIsReadToItsEnd() {
    return server ->
        server.addContextCustomizers(context -> context.setSwallowAbortedUploads(true));
  }

  @Bean
  EventTopic usageTopic() {
    return Intake.TOPIC;
  }

  @Bean
  EventTopic controlTotalTopic() {
    return ControlTotals.TOPIC;
  }

  @Bean
  JobQueue fileQueue() {
    return UsageFiles.QUEUE;
  }

  @Bean
  ApplicationRunner suspenseIsTriedAgain(
      Suspense suspense, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(suspense::retry, Duration.ofMinutes(1));
  }

  @Bean
  ApplicationRunner oldRequestsEnd(
      Discards discards, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(discards::expire, Duration.ofMinutes(10));
  }

  @Bean
  ApplicationRunner sourcesAreWatched(
      SourceWatch watch, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(watch::work, Duration.ofMinutes(1));
  }

  @Bean
  ApplicationRunner totalsAreSent(
      ControlTotals totals, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started ->
        scheduler.scheduleWithFixedDelay(totals::work, Instant.now().plus(TOTALS), TOTALS);
  }
}
