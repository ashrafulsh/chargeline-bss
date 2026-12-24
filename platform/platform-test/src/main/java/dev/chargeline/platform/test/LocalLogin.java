package dev.chargeline.platform.test;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.lifecycle.Startables;

public final class LocalLogin
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  static {
    Startables.deepStart(LocalRedis.CONTAINER, LocalKeycloak.CONTAINER).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    boolean anyPort = "0".equals(context.getEnvironment().getProperty("server.port"));
    TestPropertyValues.of(
            "server.port=" + (anyPort ? 0 : LocalKeycloak.GATEWAY_PORT),
            "chargeline.gateway.address=" + LocalKeycloak.gatewayAddress(),
            "chargeline.gateway.issuer=" + LocalKeycloak.issuer(),
            "KEYCLOAK_ADDRESS=" + LocalKeycloak.address(),
            "keycloak_gateway_client=" + LocalKeycloak.GATEWAY_SECRET)
        .applyTo(context);
    LocalRedis.properties().applyTo(context);
  }

  public static void pauseRedis() {
    Pauses.pause(LocalRedis.CONTAINER);
  }

  public static void resumeAll() {
    Pauses.resume(LocalRedis.CONTAINER, LocalKeycloak.CONTAINER);
  }
}
