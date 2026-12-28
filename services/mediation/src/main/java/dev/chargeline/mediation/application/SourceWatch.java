package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SourceWatch {

  private record Heard(
      String code, Timestamp heardAt, int minutes, Timestamp gapSince, BigDecimal suspended) {}

  private record Seen(List<Heard> sources, List<Suspense.Group> groups) {}

  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int MOST_SOURCES = 200;
  private static final Duration RECENT = Duration.ofDays(1);

  private final TenantDirectory operators;
  private final JdbcClient database;
  private final SuspenseTable suspense;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final MultiGauge ages;
  private final MultiGauge silences;
  private final MultiGauge gaps;
  private final MultiGauge shares;
  private final MultiGauge open;

  SourceWatch(
      TenantDirectory operators,
      JdbcClient database,
      SuspenseTable suspense,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics) {
    this.operators = operators;
    this.database = database;
    this.suspense = suspense;
    this.transaction = transaction;
    this.clock = clock;
    this.ages = MultiGauge.builder("cl.med.file.age.seconds").register(metrics);
    this.silences = MultiGauge.builder("cl.med.source.silence.ratio").register(metrics);
    this.gaps = MultiGauge.builder("cl.med.gap.age.seconds").register(metrics);
    this.shares = MultiGauge.builder("cl.med.file.suspended.ratio").register(metrics);
    this.open = MultiGauge.builder("cl.suspense.open").register(metrics);
  }

  public void work() {
    Map<String, Double> age = new HashMap<>();
    Map<String, Double> silence = new HashMap<>();
    Map<String, Double> gap = new HashMap<>();
    Map<String, Double> share = new HashMap<>();
    Map<String, Double> waiting = new HashMap<>();
    for (Suspicion reason : Suspicion.values()) {
      waiting.put(reason.name(), 0.0);
    }
    Instant now = clock.instant();
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      Seen seen = TenantContext.call(operator.get(), () -> seen(now));
      for (Heard source : seen.sources()) {
        double seconds = secondsSince(source.heardAt(), now);
        age.merge(source.code(), seconds, Math::max);
        silence.merge(
            source.code(), seconds / Duration.ofMinutes(source.minutes()).toSeconds(), Math::max);
        gap.merge(source.code(), secondsSince(source.gapSince(), now), Math::max);
        share.merge(source.code(), source.suspended().doubleValue(), Math::max);
      }
      seen.groups()
          .forEach(
              group -> waiting.merge(group.reason().name(), (double) group.records(), Double::sum));
    }
    ages.register(rows("source", age), true);
    silences.register(rows("source", silence), true);
    gaps.register(rows("source", gap), true);
    shares.register(rows("source", share), true);
    open.register(rows("reason", waiting), true);
  }

  private static double secondsSince(Timestamp moment, Instant now) {
    return moment == null ? 0 : Math.max(0, Duration.between(moment.toInstant(), now).toSeconds());
  }

  private Seen seen(Instant now) {
    return transaction.execute(
        status ->
            new Seen(
                database
                    .sql(
                        """
                        select s.code, coalesce(s.last_file_at, s.created_at) as heard_at,
                               s.expected_every_minutes as minutes,
                               (select min(g.opened_at) from file_gap g
                                 where g.source_id = s.id) as gap_since,
                               (select coalesce(max(f.suspended_count::numeric
                                                    / nullif(f.received_count, 0)), 0)
                                  from usage_file f
                                 where f.source_id = s.id and f.state = 'DONE'
                                   and f.id >= :recent) as suspended
                          from usage_source s
                         where s.state = 'ACTIVE'
                         order by s.code
                         limit :most
                        """)
                    .param("recent", new UUID(now.minus(RECENT).toEpochMilli() << 16, 0))
                    .param("most", MOST_SOURCES)
                    .query(Heard.class)
                    .list(),
                suspense.groups()));
  }

  private static List<MultiGauge.Row<?>> rows(String tag, Map<String, Double> values) {
    return values.entrySet().stream()
        .<MultiGauge.Row<?>>map(
            entry -> MultiGauge.Row.of(Tags.of(tag, entry.getKey()), entry.getValue()))
        .toList();
  }
}
