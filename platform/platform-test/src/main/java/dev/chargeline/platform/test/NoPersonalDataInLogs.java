package dev.chargeline.platform.test;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.core.TenantSource;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
@Import(NoPersonalDataInLogs.Capture.class)
@ExtendWith(OutputCaptureExtension.class)
public abstract class NoPersonalDataInLogs {

  private static final String MARKER = UUID.randomUUID().toString();
  private static final List<String> SECRETS =
      List.of(
          MARKER,
          "imsi-001010000000001",
          "+999 555 0100",
          "mira@example.com",
          "Miraquella Overbrooke");

  @TestConfiguration
  static class Capture {
    @Bean
    InMemorySpanExporter captured() {
      return InMemorySpanExporter.create();
    }
  }

  @Autowired private RequestMappingHandlerMapping requestMappingHandlerMapping;
  @Autowired private RestTestClient client;
  @Autowired private InMemorySpanExporter exporter;
  @Autowired private SdkTracerProvider tracing;

  @Test
  void whatPeopleSendIsInNoLineAndNoSpan(CapturedOutput output) {
    List<Endpoint> endpoints = Endpoint.forSignedInPeople(requestMappingHandlerMapping).toList();
    assertThat(endpoints).isNotEmpty();

    endpoints.forEach(endpoint -> SECRETS.forEach(secret -> call(endpoint, secret)));

    int calls = endpoints.size() * SECRETS.size();
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> output.getOut().split("\"route\":", -1).length > calls);
    tracing.forceFlush().join(5, TimeUnit.SECONDS);

    assertThat(output.getAll().lines()).noneMatch(NoPersonalDataInLogs::givesAway);
    assertThat(exporter.getFinishedSpanItems())
        .hasSizeGreaterThanOrEqualTo(calls)
        .noneMatch(span -> givesAway(span.toString()));
  }

  private static boolean givesAway(String text) {
    return SECRETS.stream().anyMatch(text::contains);
  }

  private void call(Endpoint endpoint, String secret) {
    Map<String, String> query = new LinkedHashMap<>();
    Arrays.stream(endpoint.handler().getMethodParameters())
        .filter(parameter -> parameter.hasParameterAnnotation(RequestParam.class))
        .filter(parameter -> parameter.getParameterType() == String.class)
        .map(parameter -> parameter.getParameterAnnotation(RequestParam.class).value())
        .forEach(name -> query.put(name, secret));
    query.put("unknown", secret);
    String address =
        endpoint.path().replaceAll("\\{[^}]+}", MARKER)
            + query.keySet().stream()
                .map(name -> name + "={" + name + "}")
                .collect(Collectors.joining("&", "?", ""));

    RestTestClient.RequestBodySpec request =
        client
            .method(endpoint.method())
            .uri(address, query)
            .headers(headers -> headers.setBearerAuth(token(endpoint)))
            .header("If-Match", "\"1\"");
    if (endpoint.method() != HttpMethod.GET) {
      request
          .contentType(MediaType.APPLICATION_JSON)
          .body(
              Map.of(
                  "username",
                  MARKER,
                  "firstName",
                  secret,
                  "lastName",
                  secret,
                  "reason",
                  secret,
                  "roles",
                  List.of("agent")));
    }
    request.exchange().expectBody().returnResult();
  }

  private static String token(Endpoint endpoint) {
    TestIdentity identity = LocalServices.identity();
    if (endpoint.source() == TenantSource.Kind.PLATFORM) {
      return identity.withoutTenant("platform-admin");
    }
    return identity.staff(LARKFIELD, "tenant-admin", "auditor", "agent", "billing-operator");
  }
}
