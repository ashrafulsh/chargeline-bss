package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("demo")
class TestClockIT extends RulesTest {

  @Autowired private Clock clock;

  @AfterEach
  void theRealTime() {
    assertThat(move(IDENTITY.withoutTenant("svc-commerce"), "PT0S")).isEqualTo(200);
  }

  @Test
  void theDemoTimeIsMoved() {
    assertThat(clock.instant()).isCloseTo(Instant.now(), within(Duration.ofSeconds(5)));

    assertThat(move(IDENTITY.withoutTenant("svc-commerce"), "PT3911S")).isEqualTo(200);

    assertThat(clock.instant())
        .isCloseTo(Instant.now().plusSeconds(3911), within(Duration.ofSeconds(5)));
  }

  @Test
  void aPersonCannotMoveIt() {
    assertThat(move(administrator(LARKFIELD, SOMEBODY), "PT1H")).isEqualTo(403);
    assertThat(move(IDENTITY.withoutTenant("svc-other"), "PT1H")).isEqualTo(403);
    assertThat(clock.instant()).isCloseTo(Instant.now(), within(Duration.ofSeconds(5)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"P3661D", "-P3661D", "soon"})
  void aTimeThatIsNoneIsRefused(String ahead) {
    assertThat(move(IDENTITY.withoutTenant("svc-commerce"), ahead)).isEqualTo(400);
  }

  private int move(String token, String ahead) {
    return call(
            HttpMethod.PUT,
            "/internal/" + LARKFIELD + "/test-clock",
            token,
            "{\"ahead\":\"" + ahead + "\"}",
            headers -> {})
        .getStatus()
        .value();
  }
}
