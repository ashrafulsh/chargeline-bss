package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalPostgres;
import dev.chargeline.platform.test.PinnedImages;
import dev.chargeline.platform.test.ScriptRun;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class TenantScriptIT {

  private static final List<String> DATABASES =
      List.of("commerce", "charging", "mediation", "billing", "insight");

  private static LocalPostgres postgres;

  @BeforeAll
  static void createTheTables() throws IOException {
    LocalKeycloak.start();
    postgres = LocalPostgres.durable();
    String tables = migration("V0201__tenancy") + migration("V0600__number_prefix");
    DATABASES.forEach(database -> owner(database).execute(tables));
  }

  @AfterAll
  static void stop() {
    postgres.close();
  }

  @Test
  void secondRunCompletesAScriptThatStoppedHalfWay() {
    owner("mediation").execute("alter table tenant add constraint refuses check (false) not valid");

    ScriptRun stopped = create("northwind", "Europe/Berlin");
    assertThat(stopped.exit()).isNotZero();
    List<String> first = ids("northwind");
    assertThat(first).hasSize(2);

    owner("mediation").execute("alter table tenant drop constraint refuses");
    ScriptRun complete = create("northwind", "Europe/Berlin");
    assertThat(complete.exit()).as(complete.output()).isZero();
    assertThat(ids("northwind")).hasSize(5).containsOnly(first.getFirst());
    assertThat(new KeycloakAdmin().user("admin.northwind").get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(first.getFirst())));

    ScriptRun third = create("northwind", "Europe/Berlin");
    assertThat(third.exit()).as(third.output()).isZero();
    assertThat(third.output()).contains("exists and is kept").doesNotContain("password");
    assertThat(ids("northwind")).hasSize(5).containsOnly(first.getFirst());
  }

  @Test
  void closedOperatorIsClosedInEveryDatabase() {
    assertThat(create("southwind", "America/New_York").exit()).isZero();

    ScriptRun closed = run("close", "southwind");

    assertThat(closed.exit()).as(closed.output()).isZero();
    assertThat(DATABASES)
        .allSatisfy(
            database ->
                assertThat(
                        owner(database)
                            .queryForObject(
                                "select status from tenant where slug = 'southwind'", String.class))
                    .isEqualTo("CLOSED"));
    assertThat(run("close", "nobody").exit()).isNotZero();
  }

  @Test
  void wrongZoneCreatesNothing() {
    ScriptRun refused = create("eastwind", "Europe/Atlantis");

    assertThat(refused.exit()).isNotZero();
    assertThat(ids("eastwind")).isEmpty();
  }

  @Test
  void quoteInANameIsStoredAsItIs() {
    ScriptRun created =
        run("create", "westwind", "O'Hara'); drop table tenant; --", "EUR", "UTC", "WW");

    assertThat(created.exit()).as(created.output()).isZero();
    assertThat(
            owner("insight")
                .queryForObject("select name from tenant where slug = 'westwind'", String.class))
        .isEqualTo("O'Hara'); drop table tenant; --");
  }

  private static String migration(String name) throws IOException {
    return Files.readString(
        PinnedImages.REPOSITORY.resolve(
            "platform/platform-web/src/main/resources/db/platform/" + name + ".sql"));
  }

  private static ScriptRun create(String slug, String zone) {
    return run("create", slug, "Wind Mobile", "EUR", zone, "WM");
  }

  private static ScriptRun run(String... arguments) {
    String[] command = new String[arguments.length + 1];
    command[0] = PinnedImages.REPOSITORY.resolve("scripts/tenant.sh").toString();
    System.arraycopy(arguments, 0, command, 1, arguments.length);
    return ScriptRun.of(
        Map.of(
            "CHARGELINE_POSTGRES_CONTAINER", postgres.containerId(),
            "CHARGELINE_SECRETS_DIR", LocalKeycloak.secretsFolder().toString(),
            "CHARGELINE_KEYCLOAK", LocalKeycloak.address()),
        command);
  }

  private static List<String> ids(String slug) {
    return DATABASES.stream()
        .flatMap(
            database ->
                owner(database)
                    .queryForList("select id::text from tenant where slug = ?", String.class, slug)
                    .stream())
        .toList();
  }

  private static JdbcTemplate owner(String database) {
    String role = database + "_owner";
    return new JdbcTemplate(
        new DriverManagerDataSource(postgres.url(database), role, postgres.password(role)));
  }
}
