package dev.chargeline.platform.test;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.util.TestPropertyValues;
import org.testcontainers.containers.GenericContainer;

final class LocalRedis {

  private static final String PASSWORD = UUID.randomUUID().toString();

  static final GenericContainer<?> CONTAINER = container();

  private LocalRedis() {}

  static TestPropertyValues properties() {
    return TestPropertyValues.of(
        "REDIS_HOST=127.0.0.1",
        "REDIS_PORT=" + CONTAINER.getMappedPort(6379),
        "redis_password=" + PASSWORD);
  }

  private static GenericContainer<?> container() {
    GenericContainer<?> redis =
        new GenericContainer<>(PinnedImages.named("REDIS", "redis"))
            .withCommand("redis-server", "--requirepass", PASSWORD, "--save", "");
    redis.setPortBindings(List.of("127.0.0.1::6379"));
    redis.addExposedPort(6379);
    return redis;
  }
}
