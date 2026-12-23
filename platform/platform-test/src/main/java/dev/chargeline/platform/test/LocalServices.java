package dev.chargeline.platform.test;

import java.util.List;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.boot.resttestclient.autoconfigure.RestTestClientBuilderCustomizer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.core.KafkaAdmin;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

public final class LocalServices
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private static final LocalPostgres POSTGRES = LocalPostgres.disposable();
  private static final KafkaContainer KAFKA =
      new KafkaContainer(PinnedImages.named("KAFKA", "apache/kafka"))
          .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
          .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m");

  private static final TestIdentity IDENTITY = TestIdentity.start();

  static {
    KAFKA.setPortBindings(List.of("127.0.0.1::9092"));
    Startables.deepStart(POSTGRES.container(), KAFKA).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    TestPropertyValues.of(POSTGRES.passwordsByName())
        .and("POSTGRES_ADDRESS=" + POSTGRES.address())
        .and("KAFKA_ADDRESS=" + KAFKA.getBootstrapServers())
        .and("IDENTITY_ISSUER=" + IDENTITY.issuer())
        .and("keycloak_users_client=unused")
        .and("IDENTITY_KEYS=" + IDENTITY.keysAddress())
        .applyTo(context);
    context.getBeanFactory().registerSingleton("signedInClient", signedIn());
  }

  public static TestIdentity identity() {
    return IDENTITY;
  }

  private static RestTestClientBuilderCustomizer signedIn() {
    return client ->
        client.defaultHeaders(
            headers ->
                headers.setBearerAuth(IDENTITY.staff(TestIdentity.LARKFIELD, "tenant-admin")));
  }

  public static LocalPostgres postgres() {
    return POSTGRES;
  }

  public static String kafkaAddress() {
    return KAFKA.getBootstrapServers();
  }

  public static void pauseKafka() {
    Pauses.pause(KAFKA);
  }

  public static void pausePostgres() {
    Pauses.pause(POSTGRES.container());
  }

  public static void resumeAll() {
    Pauses.resume(POSTGRES.container(), KAFKA);
  }

  public static void deleteTopic(KafkaAdmin kafkaAdmin, String topic) {
    try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
      admin.deleteTopics(List.of(topic)).all().toCompletionStage().toCompletableFuture().join();
    }
  }
}
