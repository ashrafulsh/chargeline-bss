package dev.chargeline.mediation.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("demo")
class DemoSources {

  private static final Logger LOG = LoggerFactory.getLogger(DemoSources.class);
  private static final Duration PAUSE = Duration.ofSeconds(2);

  private record DemoSource(String code, String format, int minutes, boolean overlapsLive) {}

  private final TenantDirectory operators;
  private final JdbcClient database;
  private final TransactionTemplate transaction;

  DemoSources(TenantDirectory operators, JdbcClient database, TransactionTemplate transaction) {
    this.operators = operators;
    this.database = database;
    this.transaction = transaction;
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    fill(
        "larkfield",
        List.of(
            new DemoSource("LK-PGW-01", "clg-csv-1", 60, true),
            new DemoSource("LK-ROAM-01", "clg-jsonl-1", 1440, false),
            new DemoSource("LK-BNG-01", "clg-csv-1", 1440, false)));
    fill("quillon", List.of(new DemoSource("QW-PGW-01", "clg-csv-1", 60, true)));
  }

  private void fill(String slug, List<DemoSource> sources) {
    Thread.ofVirtual()
        .name("demo-sources-" + slug)
        .start(
            () -> {
              try {
                while (!isFilled(slug, sources)) {
                  Thread.sleep(PAUSE);
                }
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
            });
  }

  private boolean isFilled(String slug, List<DemoSource> sources) {
    try {
      return operators
          .activeBySlug(slug)
          .map(operator -> isFilled(operator, sources))
          .orElse(false);
    } catch (RuntimeException failed) {
      LOG.warn("The demo sources of {} are tried again", slug, failed);
      return false;
    }
  }

  private boolean isFilled(UUID operator, List<DemoSource> sources) {
    return TenantContext.call(
        operator,
        () ->
            transaction.execute(
                status -> {
                  database
                      .sql(
                          """
                          insert into usage_source (id, tenant_id, code, format,
                            expected_every_minutes, overlaps_live)
                          select uuidv7(), ?, code, format, minutes, "overlapsLive"
                            from jsonb_to_recordset(cast(? as jsonb)) as source (
                              code text, format text, minutes int, "overlapsLive" boolean)
                          on conflict do nothing
                          """)
                      .params(operator, Json.text(sources))
                      .update();
                  return true;
                }));
  }
}
