package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalLogin;
import dev.chargeline.platform.test.TestBrowser;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    webEnvironment = WebEnvironment.DEFINED_PORT,
    properties = {
      "spring.http.clients.read-timeout=1s",
      "chargeline.gateway.hosts=localhost,host.docker.internal",
      "chargeline.gateway.logins-per-minute=1000"
    })
@ContextConfiguration(initializers = LocalLogin.class)
@AutoConfigureRestTestClient
abstract class GatewayTest {

  static final String GATEWAY = LocalKeycloak.gatewayAddress();

  @DynamicPropertySource
  static void pointAtTheStub(DynamicPropertyRegistry settings) {
    settings.add("COMMERCE_ADDRESS", StubCommerce::address);
  }

  @BeforeAll
  static void theGatewayRuns(@Autowired ApplicationContext started) {
    assertThat(started).isNotNull();
  }

  static void signedIn(TestBrowser browser, HttpHeaders headers) {
    headers.set(
        "Cookie",
        browser.cookies().entrySet().stream()
            .filter(cookie -> cookie.getKey().startsWith("__Host-cl-"))
            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
            .collect(Collectors.joining("; ")));
    headers.set("X-XSRF-TOKEN", browser.cookies().get("__Host-cl-csrf"));
  }
}
