package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.BookCheck;
import dev.chargeline.charging.application.CapPolicies;
import dev.chargeline.charging.application.Charges;
import dev.chargeline.charging.application.Markers;
import dev.chargeline.charging.application.Notices;
import dev.chargeline.charging.application.PeriodKeeper;
import dev.chargeline.charging.application.Periods;
import dev.chargeline.charging.application.Reratings;
import dev.chargeline.charging.application.SessionWatch;
import dev.chargeline.charging.application.Sweeper;
import dev.chargeline.charging.application.TaxRates;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.JobQueue;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaxRates.class)
class ChargingConfiguration {

  @Bean
  EventTopic chargeTopic() {
    return Charges.TOPIC;
  }

  @Bean
  EventTopic balanceTopic() {
    return Periods.TOPIC;
  }

  @Bean
  JobQueue noticeQueue() {
    return Notices.QUEUE;
  }

  @Bean
  JobQueue reratingQueue() {
    return Reratings.QUEUE;
  }

  @Bean
  ApplicationRunner periodsAreRenewed(
      PeriodKeeper keeper,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      @Value("${chargeline.charging.renewal-pause}") Duration pause) {
    return started -> scheduler.scheduleWithFixedDelay(keeper::work, pause);
  }

  @Bean
  ApplicationRunner capPoliciesAreThere(
      CapPolicies policies, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(policies::work, Duration.ofMinutes(1));
  }

  @Bean
  ThreadPoolTaskScheduler sweepScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("sweep-");
    scheduler.setDaemon(true);
    return scheduler;
  }

  @Bean
  @ConditionalOnBooleanProperty("chargeline.sweeper.enabled")
  ApplicationRunner silentSessionsEnd(
      Sweeper sweeper,
      ThreadPoolTaskScheduler sweepScheduler,
      @Value("${chargeline.sweeper.pause}") Duration pause) {
    return started -> sweepScheduler.scheduleWithFixedDelay(sweeper::work, pause);
  }

  @Bean
  @ConditionalOnBooleanProperty("chargeline.markers.enabled")
  ApplicationRunner periodsAreCut(
      Markers markers,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      @Value("${chargeline.markers.pause}") Duration pause) {
    return started -> scheduler.scheduleWithFixedDelay(markers::work, pause);
  }

  @Bean
  ApplicationRunner sessionsAreWatched(
      SessionWatch watch, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(watch::work, Duration.ofMinutes(1));
  }

  @Bean
  ApplicationRunner balancesAreChecked(
      BookCheck check, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(check::work, Duration.ofHours(1));
  }
}
