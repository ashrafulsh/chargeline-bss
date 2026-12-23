package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalLogin;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LocalLogin.class)
@AutoConfigureRestTestClient
class LoginLimitIT {

  @Autowired private RestTestClient client;
  @Autowired private MeterRegistry metrics;
  @Autowired private StringRedisTemplate redis;

  @BeforeEach
  void noLoginSoFar() {
    redis.delete("cl:rl:login:127.0.0.1");
  }

  @Test
  void oneAddressMayStartTwentyLoginsInAMinute() {
    for (int login = 1; login <= 20; login++) {
      assertThat(start("203.0.113." + login).toString()).startsWith(LocalKeycloak.issuer());
    }

    assertThat(start("203.0.113.21"))
        .hasToString("/login?reason=limited&return=%2Fconsole%2Finvoices");
    assertThat(metrics.counter("cl.login", "result", "limited").count()).isEqualTo(1);
  }

  @Test
  void pictureOrFrameOnAForeignPageUsesUpNobodysLogins() {
    for (int call = 1; call <= 21; call++) {
      for (String use : List.of("image", "iframe", "empty")) {
        client
            .get()
            .uri("/auth/login")
            .header("Sec-Fetch-Dest", use)
            .exchange()
            .expectStatus()
            .isForbidden();
      }
    }

    client
        .get()
        .uri("/auth/login")
        .header("Sec-Fetch-Dest", "document")
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        .value("Location", address -> assertThat(address).startsWith(LocalKeycloak.issuer()));
  }

  private URI start(String claimedAddress) {
    return client
        .get()
        .uri("/auth/login?return=/console/invoices")
        .header("X-Forwarded-For", claimedAddress)
        .header("Forwarded", "for=" + claimedAddress)
        .exchange()
        .expectStatus()
        .isFound()
        .returnResult(Void.class)
        .getResponseHeaders()
        .getLocation();
  }
}
