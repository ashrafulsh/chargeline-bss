package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.TestBrowser;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.client.RestTestClient;

@ExtendWith(OutputCaptureExtension.class)
class TraceIT extends GatewayTest {

  private static TestBrowser browser;

  @Autowired private RestTestClient anonymous;
  @Autowired private InMemorySpanExporter exporter;
  @Autowired private SdkTracerProvider tracing;

  private final String marker = UUID.randomUUID().toString();
  private final String trace = UUID.randomUUID().toString().replace("-", "");
  private RestTestClient client;

  @BeforeAll
  static void signIn() {
    browser = Staff.signedIn("nadia.agent");
  }

  @AfterAll
  static void closeTheBrowser() {
    browser.close();
  }

  @BeforeEach
  void useTheSessionAndATrace() {
    client =
        anonymous
            .mutate()
            .defaultHeaders(headers -> signedIn(browser, headers))
            .defaultHeader("traceparent", "00-" + trace + "-00f067aa0ba902b7-01")
            .build();
  }

  @Test
  void theServiceBehindGoesOnWithTheTrace(CapturedOutput output) {
    client
        .get()
        .uri("/api/commerce/v1/users/{id}?search={search}", marker, marker)
        .exchange()
        .expectStatus()
        .isCreated();

    assertThat(StubCommerce.lastRequest().getFirst("traceparent"))
        .startsWith("00-" + trace + "-")
        .doesNotContain("00f067aa0ba902b7");
    assertNothingIsGivenAway(output);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/commerce/hangs-up", "/elsewhere"})
  void aProblemNamesTheTraceAndNothingElse(String path, CapturedOutput output) {
    ProblemDetail problem =
        client
            .get()
            .uri(path + "/{token}?search={search}", marker, marker)
            .exchange()
            .expectBody(ProblemDetail.class)
            .returnResult()
            .getResponseBody();

    assertThat(problem.getProperties()).containsEntry("traceId", trace);
    assertNothingIsGivenAway(output);
  }

  @Test
  void aSignInLeavesNoCodeBehind(CapturedOutput output) {
    client
        .get()
        .uri("/auth/callback?code={code}&state={state}", marker, marker)
        .exchange()
        .expectStatus()
        .is3xxRedirection();

    assertNothingIsGivenAway(output);
  }

  private void assertNothingIsGivenAway(CapturedOutput output) {
    await().until(() -> output.getOut().contains("\"route\":"));
    assertThat(output.getAll()).doesNotContain(marker);
    assertThat(await().until(this::spans, found -> !found.isEmpty()))
        .noneMatch(span -> span.toString().contains(marker));
  }

  private List<SpanData> spans() {
    tracing.forceFlush().join(5, TimeUnit.SECONDS);
    return exporter.getFinishedSpanItems().stream()
        .filter(span -> span.getTraceId().equals(trace))
        .toList();
  }
}
