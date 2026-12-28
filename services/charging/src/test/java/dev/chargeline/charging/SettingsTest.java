package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SettingsTest {

  @Test
  void theOwnSettingsOfTheServiceWinOverThoseOfAllServices() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .run(
            context -> {
              var settings = context.getEnvironment();
              assertThat(settings.getProperty("spring.datasource.hikari.maximum-pool-size"))
                  .isEqualTo("20");
              assertThat(settings.getProperty("spring.datasource.hikari.connection-timeout"))
                  .isEqualTo("500");
              assertThat(settings.getProperty("spring.datasource.hikari.leak-detection-threshold"))
                  .isNull();
              assertThat(settings.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
            });
  }
}
