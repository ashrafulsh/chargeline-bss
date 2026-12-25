package dev.chargeline.platform.test;

import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.boot.resttestclient.autoconfigure.RestTestClientBuilderCustomizer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.core.KafkaAdmin;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

public final class LocalServices
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private static final LocalPostgres POSTGRES = LocalPostgres.disposable();
  private static final KafkaContainer KAFKA =
      new KafkaContainer(PinnedImages.named("KAFKA", "apache/kafka"))
          .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
          .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m")
          .withStartupAttempts(3);

  private static final String RABBIT_PASSWORD = UUID.randomUUID().toString();
  private static final GenericContainer<?> RABBIT =
      new GenericContainer<>(PinnedImages.named("RABBITMQ", "rabbitmq"))
          .withCopyToContainer(
              Transferable.of(
                  "default_user = chargeline\ndefault_pass = %s\nloopback_users = none\n"
                      .formatted(RABBIT_PASSWORD)),
              "/etc/rabbitmq/conf.d/30-login.conf")
          .withCopyToContainer(
              Transferable.of(
                  "[{rabbit, [{dead_letter_worker_publisher_confirm_timeout, 5000}]}].\n"),
              "/etc/rabbitmq/advanced.config")
          .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

  private static final TestIdentity IDENTITY = TestIdentity.start();

  static {
    KAFKA.setPortBindings(List.of("127.0.0.1::9092"));
    RABBIT.setPortBindings(List.of("127.0.0.1::5672"));
    Startables.deepStart(POSTGRES.container(), KAFKA, RABBIT, LocalRedis.CONTAINER).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    TestPropertyValues.of(POSTGRES.passwordsByName())
        .and("POSTGRES_ADDRESS=" + POSTGRES.address())
        .and("KAFKA_ADDRESS=" + KAFKA.getBootstrapServers())
        .and("RABBITMQ_ADDRESS=" + RABBIT.getHost() + ":" + RABBIT.getMappedPort(5672))
        .and("rabbitmq_password=" + RABBIT_PASSWORD)
        .and("IDENTITY_ISSUER=" + IDENTITY.issuer())
        .and("keycloak_users_client=unused")
        .and("keycloak_commerce_client=unused")
        .and("cursor_key=a signing key that only the tests have")
        .and("audit_key=a masking key that only the tests have")
        .and("customer_master_key=" + "5e".repeat(32))
        .and("charging_master_key=" + "6f".repeat(32))
        .and("IDENTITY_KEYS=" + IDENTITY.keysAddress())
        .applyTo(context);
    LocalRedis.properties().applyTo(context);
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

  public static void pauseRabbit() {
    Pauses.pause(RABBIT);
  }

  public static void pauseRedis() {
    Pauses.pause(LocalRedis.CONTAINER);
  }

  public static void pausePostgres() {
    Pauses.pause(POSTGRES.container());
  }

  public static void resumeAll() {
    Pauses.resume(POSTGRES.container(), KAFKA, RABBIT, LocalRedis.CONTAINER);
  }

  public static void deleteTopic(KafkaAdmin kafkaAdmin, String topic) {
    try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
      admin.deleteTopics(List.of(topic)).all().toCompletionStage().toCompletableFuture().join();
    }
  }
}
