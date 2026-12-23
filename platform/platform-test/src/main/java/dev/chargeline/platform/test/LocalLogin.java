package dev.chargeline.platform.test;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.lifecycle.Startables;

public final class LocalLogin
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private static final String REDIS_PASSWORD = UUID.randomUUID().toString();
  private static final GenericContainer<?> REDIS = redis();

  static {
    Startables.deepStart(REDIS, LocalKeycloak.CONTAINER).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    boolean anyPort = "0".equals(context.getEnvironment().getProperty("server.port"));
    TestPropertyValues.of(
            "server.port=" + (anyPort ? 0 : LocalKeycloak.GATEWAY_PORT),
            "chargeline.gateway.address=" + LocalKeycloak.gatewayAddress(),
            "chargeline.gateway.issuer=" + LocalKeycloak.issuer(),
            "KEYCLOAK_ADDRESS=" + LocalKeycloak.address(),
            "keycloak_gateway_client=" + LocalKeycloak.GATEWAY_SECRET,
            "REDIS_HOST=127.0.0.1",
            "REDIS_PORT=" + REDIS.getMappedPort(6379),
            "redis_password=" + REDIS_PASSWORD)
        .applyTo(context);
  }

  public static void pauseRedis() {
    Pauses.pause(REDIS);
  }

  public static void resumeAll() {
    Pauses.resume(REDIS, LocalKeycloak.CONTAINER);
  }

  private static GenericContainer<?> redis() {
    GenericContainer<?> redis =
        new GenericContainer<>(PinnedImages.named("REDIS", "redis"))
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD, "--save", "");
    redis.setPortBindings(List.of("127.0.0.1::6379"));
    redis.addExposedPort(6379);
    return redis;
  }
}
