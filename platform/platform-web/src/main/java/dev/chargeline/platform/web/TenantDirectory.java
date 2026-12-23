package dev.chargeline.platform.web;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class TenantDirectory {

  private final JdbcClient database;

  TenantDirectory(JdbcClient database) {
    this.database = database;
  }

  public boolean isActive(UUID tenant) {
    return database
        .sql("select exists (select 1 from tenant where id = ? and status = 'ACTIVE')")
        .param(tenant)
        .query(Boolean.class)
        .single();
  }

  public boolean exists(UUID tenant) {
    return database
        .sql("select exists (select 1 from tenant where id = ?)")
        .param(tenant)
        .query(Boolean.class)
        .single();
  }

  public Optional<UUID> after(UUID tenant) {
    return database
        .sql("select id from tenant where id > ? order by id limit 1")
        .param(tenant)
        .query(UUID.class)
        .optional();
  }

  public Optional<UUID> activeBySlug(String slug) {
    return database
        .sql("select id from tenant where slug = ? and status = 'ACTIVE'")
        .param(slug)
        .query(UUID.class)
        .optional();
  }
}
