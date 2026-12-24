package dev.chargeline.commerce.adapter;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import dev.chargeline.commerce.application.Accounts;
import dev.chargeline.commerce.application.Catalog;
import dev.chargeline.commerce.application.TaxDisplay;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.web.TenantKeys;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaxDisplay.class)
class CommerceConfiguration {

  @Bean
  EventTopic catalogTopic() {
    return Catalog.TOPIC;
  }

  @Bean
  EventTopic accountTopic() {
    return Accounts.TOPIC;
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
