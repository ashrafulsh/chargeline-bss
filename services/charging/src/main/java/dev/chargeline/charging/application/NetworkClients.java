package dev.chargeline.charging.application;

import java.util.Optional;
import java.util.UUID;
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

  private final JdbcClient database;

  NetworkClients(JdbcClient database) {
    this.database = database;
  }

  public Optional<Client> find(String id) {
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
