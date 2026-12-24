package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class TracesIT extends MessagingTest {

  private static final String SENT = "publish " + FACTS.name();
  private static final String HANDLED = "process " + FACTS.name();

  @Autowired private Tracer tracer;
  @Autowired private SdkTracerProvider tracing;
  @Autowired private InMemorySpanExporter exporter;

  @Test
  void anEventStaysInTheTraceOfItsChange() {
    Span change = inASpan(() -> publish(FACTS, numbered(freshKey(), 3)));

    awaitSpans(change, SENT, HANDLED, HANDLED, "query");

    SpanData sent = named(change, SENT).getFirst();
    assertThat(named(change, SENT)).hasSize(1);
    assertThat(sent.getParentSpanId()).isEqualTo(change.context().spanId());
    assertThat(sent.getAttributes().asMap().toString())
        .contains("messaging.system=kafka", "messaging.batch.message_count=3");
    assertThat(named(change, HANDLED))
        .allMatch(span -> span.getParentSpanId().equals(sent.getSpanId()))
        .extracting(span -> span.getAttributes().asMap().toString())
        .anyMatch(attributes -> attributes.contains("messaging.consumer.group.name=recorder"))
        .anyMatch(attributes -> attributes.contains("messaging.consumer.group.name=view"));
  }

  @Test
  void aJobStaysInTheTraceOfItsChange() {
    Span change = inASpan(() -> enqueue(WORK, List.of(message(freshKey(), 1, 0))));

    awaitSpans(change, "publish " + WORK.name(), "process " + WORK.name(), "query");

    assertThat(named(change, "process " + WORK.name()).getFirst().getParentSpanId())
        .isEqualTo(named(change, "publish " + WORK.name()).getFirst().getSpanId());
  }

  @Test
  void whatIsSaidAboutAFailureNamesTheTrace(CapturedOutput output) {
    Span event = inASpan(() -> publish(FACTS, List.of(message(freshKey(), 1, 1))));
    Span job = inASpan(() -> enqueue(WORK, List.of(message(freshKey(), 1, 1))));

    await()
        .atMost(PATIENCE)
        .untilAsserted(
            () ->
                assertThat(output.getOut().lines())
                    .anyMatch(
                        line -> line.contains("cannot handle") && line.contains(traceOf(event)))
                    .anyMatch(
                        line -> line.contains("failed on job") && line.contains(traceOf(job))));
  }

  @Test
  void changesThatTravelTogetherKeepTheirOwnTraces() {
    relays.stop();
    Span first = inASpan(() -> publish(FACTS, numbered(freshKey(), 2)));
    Span second = inASpan(() -> publish(FACTS, numbered(freshKey(), 2)));
    relays.start();

    awaitSpans(first, SENT, HANDLED, HANDLED);
    awaitSpans(second, SENT, HANDLED, HANDLED);

    assertThat(named(first, SENT)).hasSize(1);
    assertThat(named(second, SENT)).hasSize(1);
  }

  @Test
  void whatNobodyTracesLeavesNoSpan() {
    String key = freshKey();
    long before = spans().stream().filter(span -> span.getName().equals(SENT)).count();

    publish(FACTS, numbered(key, 2));

    await().atMost(PATIENCE).until(() -> effects.numbers("recorder", key).size() == 2);
    assertThat(spans().stream().filter(span -> span.getName().equals(SENT))).hasSize((int) before);
  }

  private Span inASpan(Runnable work) {
    Span span = tracer.nextSpan().name("change").start();
    try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
      assertThat(scope).isNotNull();
      work.run();
    } finally {
      span.end();
    }
    return span;
  }

  private static String traceOf(Span change) {
    return "\"traceId\":\"" + change.context().traceId() + '"';
  }

  private void awaitSpans(Span change, String... names) {
    await()
        .atMost(PATIENCE)
        .untilAsserted(
            () -> {
              List<String> missing = new ArrayList<>(List.of(names));
              of(change).forEach(span -> missing.remove(span.getName()));
              assertThat(missing).isEmpty();
            });
  }

  private List<SpanData> named(Span change, String name) {
    return of(change).stream().filter(span -> span.getName().equals(name)).toList();
  }

  private List<SpanData> of(Span change) {
    return spans().stream()
        .filter(span -> span.getTraceId().equals(change.context().traceId()))
        .toList();
  }

  private List<SpanData> spans() {
    tracing.forceFlush().join(5, TimeUnit.SECONDS);
    return exporter.getFinishedSpanItems();
  }
}
