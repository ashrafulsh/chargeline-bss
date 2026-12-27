package dev.chargeline.charging.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SessionWatch {

  private record Held(long open, Timestamp silentSince) {}

  private static final UUID BEFORE_ALL = new UUID(0, 0);

  private final TenantDirectory operators;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Clock machine = Clock.systemUTC();
  private final AtomicLong open;
  private final AtomicLong oldest;
  private final AtomicLong difference;

  SessionWatch(
      TenantDirectory operators,
      JdbcClient database,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics) {
    this.operators = operators;
    this.database = database;
    this.transaction = transaction;
    this.clock = clock;
    this.open = metrics.gauge("cl.sessions.open", new AtomicLong());
    this.oldest = metrics.gauge("cl.reserved.units.oldest.seconds", new AtomicLong());
    this.difference = metrics.gauge("cl.clock.difference.seconds", new AtomicLong());
  }

  public void work() {
    long sessions = 0;
    long seconds = 0;
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      Held held = TenantContext.call(operator.get(), this::held);
      sessions += held.open();
      if (held.silentSince() != null) {
        Duration silence = Duration.between(held.silentSince().toInstant(), clock.instant());
        seconds = Math.max(seconds, silence.toSeconds());
      }
    }
    open.set(sessions);
    oldest.set(seconds);
    difference.set(differenceToDatabase());
  }

  private Held held() {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select (select count(*) from charging_session where state = 'OPEN') as open,
                           (select min(s.last_request_at)
                              from reservation r
                              join charging_session s on s.id = r.session_id
                             where r.state = 'ACTIVE') as silent_since
                    """)
                .query(Held.class)
                .single());
  }

  private long differenceToDatabase() {
    Instant asked = machine.instant();
    Instant there =
        database.sql("select clock_timestamp()").query(Timestamp.class).single().toInstant();
    Instant middle = asked.plus(Duration.between(asked, machine.instant()).dividedBy(2));
    return Duration.between(there, middle).abs().toSeconds();
  }
}
