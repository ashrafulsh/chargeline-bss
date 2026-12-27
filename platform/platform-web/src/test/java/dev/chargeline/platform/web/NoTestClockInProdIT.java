package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;

class NoTestClockInProdIT extends RulesTest {

  @Autowired private Clock clock;
  @Autowired private ApplicationContext context;

  @Test
  void withoutTheDemoProfileTimeIsOnlyTheRealTime() {
    assertThat(clock).isEqualTo(Clock.systemUTC());
    assertThat(context.getBeansOfType(TestClock.Controller.class)).isEmpty();
    assertThat(
            call(
                    HttpMethod.PUT,
                    "/internal/" + LARKFIELD + "/test-clock",
                    IDENTITY.withoutTenant("svc-commerce"),
                    "{\"ahead\":\"PT1H\"}",
                    headers -> {})
                .getStatus()
                .value())
        .isEqualTo(404);
  }
}
