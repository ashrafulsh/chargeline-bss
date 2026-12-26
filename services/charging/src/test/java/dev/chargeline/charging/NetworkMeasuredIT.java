package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "chargeline.charging.warm-up=5s")
@Import(NetworkMeasuredIT.Capture.class)
class NetworkMeasuredIT extends NetworkTest {

  private static final Pattern PRACTICE = Pattern.compile("ready after ([1-9]\\d*) practice");

  @TestConfiguration
  static class Capture {
    @Bean
    InMemorySpanExporter captured() {
      return InMemorySpanExporter.create();
    }
  }

  @Autowired private MeterRegistry metrics;
  @Autowired private InMemorySpanExporter exporter;
  @Autowired private SdkTracerProvider tracing;

  @Autowired
  @Qualifier("warmUp")
  private ApplicationRunner warmUp;

  private UUID line;

  @BeforeEach
  void aLine() {
    itIs("2027-01-05T10:00:00Z");
    line = lineWith("0.00", 100, false, "5.00");
  }

  @Test
  void practiceBeforeTheFirstCallLeavesNothingBehind(CapturedOutput output) {
    assertThat(output.getAll())
        .containsPattern(PRACTICE)
        .doesNotContain("practice sessions stopped");
    for (String trace :
        List.of(
            "select count(*) from charging_session where client_id = 'warm-up'",
            "select count(*) from charged_subscription where supi = 'imsi-000000000000000'",
            "select count(*) from price_plan_snapshot where content ->> 'code' = 'WARM-UP'")) {
      assertThat(owner().queryForObject(trace, Long.class)).as(trace).isZero();
    }
  }

  @Test
  void practiceSessionsNeverWaitForEachOther() {
    CompletableFuture<Void> practice =
        CompletableFuture.runAsync(
            () -> assertThatCode(() -> warmUp.run(null)).doesNotThrowAnyException());
    int looks = 0;
    int waiting = 0;
    while (!practice.isDone()) {
      looks++;
      waiting +=
          owner()
              .queryForObject(
                  "select count(*) from pg_locks where not granted and locktype = 'transactionid'",
                  Integer.class);
    }
    practice.join();
    assertThat(looks).isGreaterThan(10);
    assertThat(waiting).as("seen waiting in %d looks", looks).isZero();
  }

  @Test
  void everyAnswerIsCountedByCallAndResult() {
    long created = calls("create", "201");
    long updated = calls("update", "200");
    long refused = calls("create", "400");
    long unknown = calls("other", "404");
    double grants = grants();

    Reply session = open(line);
    update(session, asking(using(report(2), 10, 1, MIB), 10));
    update(session, asking(using(report(2), 10, 1, MIB), 10));
    send(BASE, report(7));
    send(BASE + "/x/y", report(1));

    assertThat(calls("create", "201")).isEqualTo(created + 1);
    assertThat(calls("update", "200")).isEqualTo(updated + 2);
    assertThat(calls("create", "400")).isEqualTo(refused + 1);
    assertThat(calls("other", "404")).isEqualTo(unknown + 1);
    assertThat(grants()).as("an answer that is sent again grants nothing").isEqualTo(grants + 2);
  }

  @Test
  void aSpanNamesTheSessionAndItsGroupsAndNeverTheSubscriber() {
    exporter.reset();

    Reply created = open(line);

    tracing.forceFlush().join(5, TimeUnit.SECONDS);
    String session = created.location().substring(created.location().lastIndexOf('/') + 1);
    List<SpanData> spans = exporter.getFinishedSpanItems();
    assertThat(spans)
        .anySatisfy(
            span ->
                assertThat(span.getAttributes().toString())
                    .contains("charging.session=\"" + session)
                    .contains("charging.groups=\"10\""));
    assertThat(spans).noneMatch(span -> span.toString().contains(subscriber(line)));
  }

  private long calls(String operation, String result) {
    Timer timer = metrics.find("cl.nchf").tags("operation", operation, "result", result).timer();
    return timer == null ? 0 : timer.count();
  }

  private double grants() {
    Counter counter = metrics.find("cl.grants").tags("group", "10").counter();
    return counter == null ? 0 : counter.count();
  }
}
