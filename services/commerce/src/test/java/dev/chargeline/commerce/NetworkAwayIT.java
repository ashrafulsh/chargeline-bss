package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "chargeline.activation=")
class NetworkAwayIT extends LineTest {

  @Test
  void withoutAWayToTheNetworkNoLineIsMade() {
    Answer refused = newLine(account, field20);

    assertThat(refused.status()).isEqualTo(503);
    assertThat(refused.problem()).isEqualTo("activation.away");
    assertThat(count("select count(*) from subscription")).isZero();
    assertThat(count("select count(*) from msisdn where state = 'ASSIGNED'")).isZero();
  }
}
