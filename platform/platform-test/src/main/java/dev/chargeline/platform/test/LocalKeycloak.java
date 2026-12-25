package dev.chargeline.platform.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

public final class LocalKeycloak
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  static final String GATEWAY_SECRET = UUID.randomUUID().toString();
  static final int GATEWAY_PORT = LocalPostgres.freePort();
  private static final String USERS_SECRET = UUID.randomUUID().toString();
  private static final String COMMERCE_SECRET = UUID.randomUUID().toString();
  private static final String ADMIN_PASSWORD = UUID.randomUUID().toString();
  private static final int PORT = LocalPostgres.freePort();
  private static final Path SECRETS = secrets();
  static final GenericContainer<?> CONTAINER = container();

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    start();
    TestPropertyValues.of(
            "KEYCLOAK_ADDRESS=" + address(),
            "keycloak_users_client=" + USERS_SECRET,
            "keycloak_commerce_client=" + COMMERCE_SECRET)
        .applyTo(context);
  }

  public static void start() {
    CONTAINER.start();
  }

  public static String gatewayAddress() {
    return "http://localhost:" + GATEWAY_PORT;
  }

  public static String address() {
    return "http://localhost:" + PORT;
  }

  public static String issuer() {
    return address() + "/realms/chargeline";
  }

  public static String adminPassword() {
    return ADMIN_PASSWORD;
  }

  public static Path secretsFolder() {
    return SECRETS;
  }

  public static void pause() {
    Pauses.pause(CONTAINER);
  }

  public static void resume() {
    Pauses.resume(CONTAINER);
  }

  private static GenericContainer<?> container() {
    Path realm = PinnedImages.REPOSITORY.resolve("deploy/compose/keycloak/realm.json");
    GenericContainer<?> keycloak =
        new GenericContainer<>(PinnedImages.named("KEYCLOAK", "keycloak/keycloak"))
            .withCopyFileToContainer(
                MountableFile.forHostPath(realm), "/opt/keycloak/data/import/chargeline-realm.json")
            .withCopyToContainer(Transferable.of(ADMIN_PASSWORD), "/run/secrets/keycloak_admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
            .withEnv("KC_HOSTNAME", address())
            .withEnv("KC_HOSTNAME_BACKCHANNEL_DYNAMIC", "true")
            .withEnv("GATEWAY_CLIENT_SECRET", GATEWAY_SECRET)
            .withEnv("USERS_CLIENT_SECRET", USERS_SECRET)
            .withEnv("COMMERCE_CLIENT_SECRET", COMMERCE_SECRET)
            .withEnv("GATEWAY_ADDRESS", gatewayAddress())
            .withEnv("GATEWAY_INSIDE_ADDRESS", "http://host.docker.internal:" + GATEWAY_PORT)
            .withExtraHost("host.docker.internal", "host-gateway")
            .withCommand("start-dev", "--import-realm")
            .waitingFor(
                Wait.forHttp("/realms/chargeline")
                    .forPort(8080)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    keycloak.setPortBindings(List.of("127.0.0.1:" + PORT + ":8080"));
    keycloak.addExposedPort(8080);
    return keycloak;
  }

  private static Path secrets() {
    try {
      Path folder = Files.createTempDirectory("chargeline-login");
      folder.toFile().deleteOnExit();
      return Files.writeString(folder.resolve("keycloak_admin"), ADMIN_PASSWORD).getParent();
    } catch (IOException refused) {
      throw new UncheckedIOException(refused);
    }
  }
}
