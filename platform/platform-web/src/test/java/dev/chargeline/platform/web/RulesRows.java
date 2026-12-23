package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional
class RulesRows {

  private final JdbcClient database;

  RulesRows(JdbcClient database) {
    this.database = database;
  }

  UUID add(String label) {
    UUID id = UUID.randomUUID();
    database
        .sql(
            "insert into rules (tenant_id, id, label)"
                + " select ?, ?, ? from pg_sleep(case when ? like 'slow%' then 1 else 0 end)")
        .params(TenantContext.require(), id, label, label)
        .update();
    return id;
  }

  long count(String label) {
    return database
        .sql("select count(*) from rules where label = ?")
        .param(label)
        .query(Long.class)
        .single();
  }

  long version(UUID id) {
    return database
        .sql("select version from rules where id = ?")
        .param(id)
        .query(Long.class)
        .single();
  }

  Optional<Long> rename(UUID id, long version, String label) {
    return database
        .sql(
            "update rules set label = ?, version = version + 1 where id = ? and version = ?"
                + " returning version")
        .params(label, id, version)
        .query(Long.class)
        .optional();
  }

  List<RulesController.Item> after(String prefix, List<String> position, int size) {
    boolean first = position.isEmpty();
    return database
        .sql(
            "select id, label from rules where label like ? || '%'"
                + " and (? or (label, id) > (?, ?::uuid)) order by label, id limit ?")
        .params(
            prefix,
            first,
            first ? "" : position.getFirst(),
            first ? new UUID(0, 0).toString() : position.getLast(),
            size)
        .query(RulesController.Item.class)
        .list();
  }
}
