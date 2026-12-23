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
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

public final class LocalLogin
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private static final String CLIENT_SECRET = UUID.randomUUID().toString();
  private static final String ADMIN_PASSWORD = UUID.randomUUID().toString();
  private static final String REDIS_PASSWORD = UUID.randomUUID().toString();
  private static final int GATEWAY_PORT = LocalPostgres.freePort();
  private static final int KEYCLOAK_PORT = LocalPostgres.freePort();
  private static final Path SECRETS = secrets();
  private static final GenericContainer<?> REDIS = redis();
  private static final GenericContainer<?> KEYCLOAK = keycloak();

  static {
    Startables.deepStart(REDIS, KEYCLOAK).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    boolean anyPort = "0".equals(context.getEnvironment().getProperty("server.port"));
    TestPropertyValues.of(
            "server.port=" + (anyPort ? 0 : GATEWAY_PORT),
            "chargeline.gateway.address=" + gatewayAddress(),
            "chargeline.gateway.issuer=" + issuer(),
            "KEYCLOAK_ADDRESS=" + keycloakAddress(),
            "keycloak_gateway_client=" + CLIENT_SECRET,
            "REDIS_HOST=127.0.0.1",
            "REDIS_PORT=" + REDIS.getMappedPort(6379),
            "redis_password=" + REDIS_PASSWORD)
        .applyTo(context);
  }

  public static String gatewayAddress() {
    return "http://localhost:" + GATEWAY_PORT;
  }

  public static String keycloakAddress() {
    return "http://localhost:" + KEYCLOAK_PORT;
  }

  public static String issuer() {
    return keycloakAddress() + "/realms/chargeline";
  }

  public static String adminPassword() {
    return ADMIN_PASSWORD;
  }

  public static Path secretsFolder() {
    return SECRETS;
  }

  public static void pauseKeycloak() {
    Pauses.pause(KEYCLOAK);
  }

  public static void pauseRedis() {
    Pauses.pause(REDIS);
  }

  public static void resumeAll() {
    Pauses.resume(REDIS, KEYCLOAK);
  }

  private static GenericContainer<?> redis() {
    GenericContainer<?> redis =
        new GenericContainer<>(PinnedImages.named("REDIS", "redis"))
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD, "--save", "");
    redis.setPortBindings(List.of("127.0.0.1::6379"));
    redis.addExposedPort(6379);
    return redis;
  }

  private static GenericContainer<?> keycloak() {
    Path realm = PinnedImages.REPOSITORY.resolve("deploy/compose/keycloak/realm.json");
    GenericContainer<?> keycloak =
        new GenericContainer<>(PinnedImages.named("KEYCLOAK", "keycloak/keycloak"))
            .withCopyFileToContainer(
                MountableFile.forHostPath(realm), "/opt/keycloak/data/import/chargeline-realm.json")
            .withCopyToContainer(Transferable.of(ADMIN_PASSWORD), "/run/secrets/keycloak_admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
            .withEnv("KC_HOSTNAME", keycloakAddress())
            .withEnv("KC_HOSTNAME_BACKCHANNEL_DYNAMIC", "true")
            .withEnv("GATEWAY_CLIENT_SECRET", CLIENT_SECRET)
            .withEnv("GATEWAY_ADDRESS", gatewayAddress())
            .withEnv("GATEWAY_INSIDE_ADDRESS", "http://host.docker.internal:" + GATEWAY_PORT)
            .withExtraHost("host.docker.internal", "host-gateway")
            .withCommand("start-dev", "--import-realm")
            .waitingFor(
                Wait.forHttp("/realms/chargeline")
                    .forPort(8080)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    keycloak.setPortBindings(List.of("127.0.0.1:" + KEYCLOAK_PORT + ":8080"));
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
