package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional
class ProbeRows {

  private final JdbcClient database;

  ProbeRows(JdbcClient database) {
    this.database = database;
  }

  UUID add(String label) {
    return addFor(TenantContext.require(), label);
  }

  UUID addFor(UUID owner, String label) {
    UUID id = UUID.randomUUID();
    database
        .sql("insert into probe (tenant_id, id, label) values (?, ?, ?)")
        .params(owner, id, label)
        .update();
    return id;
  }

  int rename(UUID id, String label) {
    return database.sql("update probe set label = ? where id = ?").params(label, id).update();
  }

  int remove(UUID id) {
    return database.sql("delete from probe where id = ?").param(id).update();
  }

  List<UUID> owners() {
    return database.sql("select distinct tenant_id from probe").query(UUID.class).list();
  }

  List<UUID> ownersAfter(double seconds) {
    database.sql("select pg_sleep(?)").param(seconds).query().listOfRows();
    return owners();
  }

  int connection() {
    return database.sql("select pg_backend_pid()").query(Integer.class).single();
  }
}
