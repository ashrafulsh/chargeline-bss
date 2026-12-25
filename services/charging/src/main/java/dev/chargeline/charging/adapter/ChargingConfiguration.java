package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.BookCheck;
import dev.chargeline.charging.application.Charges;
import dev.chargeline.charging.application.PeriodKeeper;
import dev.chargeline.charging.application.Periods;
import dev.chargeline.charging.application.TaxRates;
import dev.chargeline.platform.messaging.EventTopic;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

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
  ApplicationRunner periodsAreRenewed(
      PeriodKeeper keeper,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      @Value("${chargeline.charging.renewal-pause}") Duration pause) {
    return started -> scheduler.scheduleWithFixedDelay(keeper::work, pause);
  }

  @Bean
  ApplicationRunner balancesAreChecked(
      BookCheck check, @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> scheduler.scheduleWithFixedDelay(check::work, Duration.ofHours(1));
  }
}
