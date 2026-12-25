package dev.chargeline.billing.adapter;

import dev.chargeline.platform.messaging.EventTopic;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BillingConfiguration {

  @Bean
  EventTopic receivableTopic() {
    return EventTopic.kept("billing.receivable.v1", Duration.ofDays(45));
  }
}
