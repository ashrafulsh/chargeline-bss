package dev.chargeline.platform.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.config.import=classpath:telemetry.yaml",
      "spring.application.name=shop",
      "management.endpoints.web.exposure.include=health"
    })
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
class TelemetryTest {

  @TestConfiguration
  static class Capture {
    @Bean
    InMemorySpanExporter captured() {
      return InMemorySpanExporter.create();
    }
  }

  @Autowired private RestTestClient client;
  @Autowired private InMemorySpanExporter exporter;
  @Autowired private SdkTracerProvider tracing;
  @LocalServerPort private int port;

  private final String marker = UUID.randomUUID().toString();
  private final String trace = UUID.randomUUID().toString().replace("-", "");
  private final String parent = "00-" + trace + "-00f067aa0ba902b7-01";

  @Test
  void aRequestLeavesOneLineAndOneSpanWithItsRoute(CapturedOutput output) {
    client
        .get()
        .uri("/pay/{token}?back={back}", marker, marker)
        .header("traceparent", parent)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(access(output))
        .singleElement()
        .satisfies(
            line -> assertThat(line.path("message").asString()).isEqualTo("GET /pay/{token} 200"));
    assertThat(spans())
        .singleElement()
        .satisfies(
            span -> {
              assertThat(span.getName()).isEqualTo("http get /pay/{token}");
              assertThat(span.toString()).doesNotContain(marker);
            });
    assertThat(output.getOut()).doesNotContain(marker);
  }

  @Test
  void anAddressThatNothingAnswersIsNotWrittenDown(CapturedOutput output) {
    client
        .get()
        .uri("/nowhere/{token}?q={q}", marker, marker)
        .header("traceparent", parent)
        .exchange()
        .expectStatus()
        .isNotFound();

    assertThat(access(output)).hasSize(1);
    assertThat(spans()).isNotEmpty().noneMatch(span -> span.toString().contains(marker));
    assertThat(output.getAll()).doesNotContain(marker);
  }

  @Test
  void anAddressThatTheServerCannotReadIsNotWrittenDown(CapturedOutput output) throws IOException {
    assertThat(rawStatus("GET /pay/" + marker + "|<x> HTTP/1.1")).isEqualTo("HTTP/1.1 400");
    assertThat(output.getAll()).doesNotContain(marker);
  }

  @Test
  void aValueThatCannotBeDecodedIsNotWrittenDown(CapturedOutput output) throws IOException {
    assertThat(rawStatus("GET /say?text=" + marker + "%2 HTTP/1.1")).isEqualTo("HTTP/1.1 400");

    await().until(() -> output.getOut().contains("GET /say 400"));
    assertThat(output.getAll()).doesNotContain(marker);
  }

  @Test
  void aMethodThatNobodyKnowsIsNotWrittenDown(CapturedOutput output) throws IOException {
    rawStatus(marker + " /pay/1 HTTP/1.1\r\ntraceparent: " + parent);

    assertThat(spans()).isNotEmpty().noneMatch(span -> span.toString().contains(marker));
    assertThat(output.getAll()).doesNotContain(marker);
  }

  @Test
  void aFailureKeepsItsClassAndLosesItsText(CapturedOutput output) {
    client
        .get()
        .uri("/break/{token}", marker)
        .header("traceparent", parent)
        .exchange()
        .expectStatus()
        .is5xxServerError();

    assertThat(access(output))
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.path("message").asString()).isEqualTo("GET /break/{token} 500");
              assertThat(line.at("/log/level").asString()).isEqualTo("ERROR");
              assertThat(line.at("/error/stack_trace").asString())
                  .contains("IllegalStateException", "no account for ***");
            });
    assertThat(spans())
        .isNotEmpty()
        .allSatisfy(
            span -> assertThat(span.toString()).doesNotContain(marker, "mira", "no account"))
        .anySatisfy(span -> assertThat(span.toString()).contains("IllegalStateException"));
    assertThat(output.getAll()).contains("no account for ***").doesNotContain(marker, "mira");
  }

  @Test
  void everyLineIsOneObjectWhateverIsSaid(CapturedOutput output) {
    client
        .get()
        .uri("/say?text={text}", "x\n{\"message\":\"forged\"}\r\nimsi-001010000000001")
        .header("traceparent", parent)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(access(output)).hasSize(1);
    assertThat(lines(output))
        .hasSizeGreaterThanOrEqualTo(3)
        .noneMatch(line -> line.path("message").asString().equals("forged"));
    assertThat(output.getAll()).doesNotContain("001010000000001");
  }

  @Test
  void theTraceOfTheCallerGoesOn() {
    client.get().uri("/pay/1").header("traceparent", parent).exchange().expectStatus().isOk();

    assertThat(ShopApplication.SEEN_TRACE).hasValue(trace);
    assertThat(spans()).hasSize(1);
  }

  @ParameterizedTest
  @CsvSource({"0af7651916cd43dd8448eb211c80319c, 00", "0af7651916cd43dd7fffffffffffffff, 01"})
  void aCallerCannotAskToBeLeftOut(String asked, String flags) {
    client
        .get()
        .uri("/pay/1")
        .header("traceparent", "00-" + asked + "-00f067aa0ba902b7-" + flags)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(spans(asked)).hasSize(1);
  }

  @Test
  void aTraceThatIsNoneIsReplaced() {
    client
        .get()
        .uri("/pay/1")
        .header("traceparent", parent + "0".repeat(200 - parent.length()))
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(ShopApplication.SEEN_TRACE.get()).hasSize(32).isNotEqualTo(trace);
  }

  @Test
  void whatTheCallerAddsToATraceIsNotKept(CapturedOutput output) {
    client
        .get()
        .uri("/pay/1")
        .header("traceparent", parent)
        .header("tracestate", "x=" + marker)
        .header("baggage", "person=" + marker)
        .exchange()
        .expectStatus()
        .isOk();

    assertThat(spans())
        .singleElement()
        .satisfies(span -> assertThat(span.toString()).doesNotContain(marker));
    assertThat(output.getAll()).doesNotContain(marker);
  }

  @Test
  void aProblemNamesItsTrace() {
    ProblemDetail problem =
        client
            .get()
            .uri("/refuse/1")
            .header("traceparent", parent)
            .exchange()
            .expectStatus()
            .isEqualTo(409)
            .expectBody(ProblemDetail.class)
            .returnResult()
            .getResponseBody();
    assertThat(problem.getProperties()).containsEntry("traceId", trace);
  }

  @Test
  void aHealthCheckLeavesNothing(CapturedOutput output) {
    for (String address : List.of("/actuator/health", "/actuator/health/liveness", "/pay/1")) {
      client.get().uri(address).header("traceparent", parent).exchange().expectStatus().isOk();
    }

    assertThat(access(output))
        .extracting(line -> line.path("route").asString())
        .containsExactly("/pay/{token}");
    assertThat(spans()).extracting(SpanData::getName).containsExactly("http get /pay/{token}");
  }

  @Test
  void aSearchForOpenDoorsIsWrittenDown(CapturedOutput output) {
    client
        .get()
        .uri("/actuator/heapdump")
        .header("traceparent", parent)
        .exchange()
        .expectStatus()
        .isNotFound();

    assertThat(access(output)).hasSize(1);
  }

  private String rawStatus(String start) throws IOException {
    try (Socket raw = new Socket("127.0.0.1", port)) {
      raw.getOutputStream()
          .write((start + "\r\nHost: localhost\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      return new String(raw.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
    }
  }

  private List<SpanData> spans() {
    return spans(trace);
  }

  private List<SpanData> spans(String wanted) {
    return await()
        .until(
            () -> {
              tracing.forceFlush().join(5, TimeUnit.SECONDS);
              return exporter.getFinishedSpanItems().stream()
                  .filter(span -> span.getTraceId().equals(wanted))
                  .toList();
            },
            found -> !found.isEmpty());
  }

  private List<JsonNode> access(CapturedOutput output) {
    return await()
        .until(
            () ->
                lines(output).stream()
                    .filter(line -> line.has("route"))
                    .filter(line -> line.path("traceId").asString().equals(trace))
                    .toList(),
            found -> !found.isEmpty());
  }

  private static List<JsonNode> lines(CapturedOutput output) {
    JsonMapper json = JsonMapper.shared();
    return output.getOut().lines().filter(line -> !line.isBlank()).map(json::readTree).toList();
  }
}
