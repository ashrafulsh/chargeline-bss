package dev.chargeline.mediation.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Identifiers {

  public record LineFact(
      UUID subscriptionId,
      UUID accountId,
      long version,
      String state,
      String supi,
      String msisdn,
      String accessRef,
      Instant effectiveAt,
      Instant activatedAt,
      Instant terminatedAt) {}

  private final JdbcClient database;

  Identifiers(JdbcClient database) {
    this.database = database;
  }

  public void learn(List<LineFact> lines) {
    if (!lines.isEmpty()) {
      database
          .sql("select map_lines(cast(? as jsonb))::text")
          .param(Json.text(lines))
          .query()
          .singleRow();
    }
  }
}
