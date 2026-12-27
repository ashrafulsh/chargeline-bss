package dev.chargeline.commerce.adapter;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import dev.chargeline.commerce.adapter.generated.FalloutCode;
import dev.chargeline.commerce.application.Accounts;
import dev.chargeline.commerce.application.Catalog;
import dev.chargeline.commerce.application.LineKeeper;
import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.commerce.application.OrderEngine;
import dev.chargeline.commerce.application.Orders;
import dev.chargeline.commerce.application.TaskFlow;
import dev.chargeline.commerce.application.TaxDisplay;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.web.TenantKeys;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaxDisplay.class)
class CommerceConfiguration {

  @Bean
  Converter<String, FalloutCode> falloutCodeOfAQuery() {
    return FalloutCode::fromValue;
  }

  @Bean
  EventTopic catalogTopic() {
    return Catalog.TOPIC;
  }

  @Bean
  EventTopic accountTopic() {
    return Accounts.TOPIC;
  }

  @Bean
  EventTopic orderTopic() {
    return Orders.TOPIC;
  }

  @Bean
  JobQueue networkQueue() {
    return TaskFlow.QUEUE;
  }

  @Bean
  JobQueue purchaseQueue() {
    return TaskFlow.PURCHASES;
  }

  @Bean
  JobQueue notificationQueue() {
    return Notifications.QUEUE;
  }

  @Bean
  JobQueue urgentNotificationQueue() {
    return Notifications.URGENT_QUEUE;
  }

  @Bean
  ThreadPoolTaskScheduler fulfilmentScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("fulfilment-");
    scheduler.setDaemon(true);
    return scheduler;
  }

  @Bean
  ApplicationRunner ordersAreWorkedOn(
      OrderEngine engine,
      ThreadPoolTaskScheduler fulfilmentScheduler,
      @Value("${chargeline.commerce.engine-pause}") Duration pause) {
    return started -> fulfilmentScheduler.scheduleWithFixedDelay(engine::work, pause);
  }

  @Bean
  ApplicationRunner linesAreKept(
      LineKeeper keeper,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      @Value("${chargeline.commerce.keeper-pause}") Duration pause) {
    return started -> scheduler.scheduleWithFixedDelay(keeper::work, pause);
  }

  @Bean
  ApplicationRunner messagesAreSentWhenDue(
      Notifications notifications,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      @Value("${chargeline.notifications.pause}") Duration pause) {
    return started -> scheduler.scheduleWithFixedDelay(notifications::sendWhatIsDue, pause);
  }

  @Bean
  TenantKeys customerKeys(
      JdbcClient database, Clock clock, @Value("${customer_master_key:}") String masterKey) {
    return new TenantKeys(database, clock, "customer_master_key", masterKey);
  }

  @Bean
  JsonMapperBuilderCustomizer valuesHaveTheirOwnType() {
    return json ->
        json.changeDefaultNullHandling(nulls -> JsonSetter.Value.construct(Nulls.FAIL, Nulls.FAIL))
            .withCoercionConfig(
                LogicalType.Textual,
                text ->
                    text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .withCoercionConfig(
                LogicalType.Integer,
                number ->
                    number
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
            .withCoercionConfig(
                LogicalType.Boolean,
                flag ->
                    flag.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail));
  }
}
