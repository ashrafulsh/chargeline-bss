package dev.chargeline.charging.application;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.security.auth.x500.X500Principal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class NetworkClients {

  public record Client(
      String id,
      UUID operator,
      String operatorName,
      String certSubject,
      String notifyPrefix,
      boolean filesToo,
      String redirectTo) {

    public boolean isShownBy(String subject) {
      return subject != null && new X500Principal(certSubject).equals(new X500Principal(subject));
    }
  }

  private record Known(Client client, long until) {}

  private static final long FRESH = Duration.ofSeconds(5).toNanos();

  private final JdbcClient database;
  private final Map<String, Known> known = new ConcurrentHashMap<>();

  NetworkClients(JdbcClient database) {
    this.database = database;
  }

  public Optional<Client> find(String id) {
    if (id == null) {
      return Optional.empty();
    }
    Known kept = known.get(id);
    if (kept != null && kept.until() - System.nanoTime() > 0) {
      return Optional.of(kept.client());
    }
    Optional<Client> found = read(id);
    found.ifPresentOrElse(
        client -> known.put(id, new Known(client, System.nanoTime() + FRESH)),
        () -> known.remove(id));
    return found;
  }

  private Optional<Client> read(String id) {
    return database
        .sql(
            """
            select n.client_id as id, n.tenant_id as operator, t.slug as operator_name,
                   n.cert_subject, n.notify_prefix, n.files_too,
                   n.redirect_to
              from network_client(?) n
              join tenant t on t.id = n.tenant_id
            """)
        .param(id)
        .query(Client.class)
        .optional();
  }
}
