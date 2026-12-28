package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.mediation.application.SourceWatch;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SourceWatchIT extends MediationTest {

  private static final String OTHER = "TT-WATCHED";

  @Autowired private SourceWatch watch;
  @Autowired private MeterRegistry metrics;

  @Test
  void silenceGapsAndSuspenseCanBeSeen() {
    source(OTHER, "clg-csv-1", true);
    line(NUMBER);
    loaded(new UsageFileText(OTHER, 1).with("a", NUMBER, 5));
    loaded(new UsageFileText(OTHER, 3).with("b", NUMBER, 5).with("c", "+9995559999", 5));
    assertThat(get(tomas(), "/sources").body().at("/items/1/silent").asBoolean()).isFalse();

    itIs("2027-01-16T12:00:00Z");
    watch.work();

    assertThat(gauge("cl.med.file.age.seconds")).isEqualTo(9000);
    assertThat(gauge("cl.med.source.silence.ratio")).isEqualTo(2.5);
    assertThat(gauge("cl.med.gap.age.seconds")).isEqualTo(9000);
    assertThat(gauge("cl.med.file.suspended.ratio")).isEqualTo(0.5);
    assertThat(metrics.get("cl.suspense.open").tag("reason", "UNKNOWN_IDENTIFIER").gauge().value())
        .isGreaterThanOrEqualTo(1);
    assertThat(get(tomas(), "/sources").body().at("/items/1/silent").asBoolean()).isTrue();
  }

  private double gauge(String name) {
    return metrics.get(name).tag("source", OTHER).gauge().value();
  }
}
