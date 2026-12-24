package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.HealthContract;
import dev.chargeline.platform.test.LocalLogin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalLogin.class)
class HealthIT extends HealthContract {

  @Autowired private RedisConnectionFactory redis;

  @Test
  void theSessionStoreIsConnectedBeforeTheFirstVisitor() {
    try (RedisConnection connection = redis.getConnection()) {
      assertThat(connection.serverCommands().info("commandstats")).containsKey("cmdstat_ping");
    }
  }
}
