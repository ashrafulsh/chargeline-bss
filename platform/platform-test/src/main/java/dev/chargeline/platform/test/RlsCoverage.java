package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LocalServices.class)
public abstract class RlsCoverage {

  private static final String POLICY =
      "(tenant_id = (NULLIF(current_setting('app.tenant_id'::text, true), ''::text))::uuid)";

  @Autowired private JdbcClient database;

  @Test
  protected void everyTenantTableIsProtected() {
    assertThat(
            names(
                """
                select c.relname
                  from pg_class c
                  join pg_attribute a on a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped
                 where c.relnamespace = 'public'::regnamespace
                   and c.relkind in ('r', 'p')
                   and not c.relispartition
                   and c.relname not in ('outbox_event', 'inbox_message', 'nf_registration')
                   and (c.relrowsecurity
                            and c.relforcerowsecurity
                            and a.attnotnull
                            and (select array_agg(p.polpermissive and p.polcmd = '*' and p.polroles = '{0}'
                                          and pg_get_expr(p.polqual, p.polrelid) = :policy
                                          and pg_get_expr(p.polwithcheck, p.polrelid) = :policy)
                                   from pg_policy p
                                  where p.polrelid = c.oid) = '{t}') is not true
                """
                    .replace(":policy", "$$" + POLICY + "$$")))
        .as("tables with tenant_id and without the forced tenant policy")
        .isEmpty();
  }

  @Test
  void onlyKnownTablesHaveNoTenant() {
    assertThat(
            names(
                """
                select c.relname
                  from pg_class c
                 where c.relnamespace = 'public'::regnamespace
                   and c.relkind in ('r', 'p')
                   and not exists (select 1 from pg_attribute a
                                    where a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped)
                """))
        .isSubsetOf("tenant", "flyway_schema_history", "inbox_message");
  }

  @Test
  void theAppRoleCannotPassByThePolicies() {
    assertThat(
            names(
                """
                select r.rolname from pg_roles r
                 where r.rolname = current_user and (r.rolsuper or r.rolbypassrls or r.rolcreaterole)
                union all
                select c.relname from pg_class c
                 where pg_get_userbyid(c.relowner) = current_user
                union all
                select c.relname from pg_class c
                 where c.relispartition and c.relkind in ('r', 'p')
                   and has_table_privilege(c.oid, 'select, insert, update, delete, truncate')
                """))
        .as("a stronger role, an owned table or a right on a partition")
        .isEmpty();
  }

  @Test
  void aPlanNeverDependsOnTheTenantItWasMadeFor() {
    assertThat(
            names(
                """
                select part.relid::text
                  from pg_policy p
                 cross join lateral (
                   select p.polrelid::regclass as relid
                   union select relid from pg_partition_tree(p.polrelid)) part
                  join pg_attribute a on a.attrelid = part.relid and a.attname = 'tenant_id'
                 where p.polname = 'tenant_rows' and a.attstattarget is distinct from 0
                """))
        .as("tables whose cached plans fit only the tenant that asked first")
        .isEmpty();
  }

  private List<String> names(String query) {
    return database.sql(query).query(String.class).list();
  }
}
