package dev.chargeline.platform.test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.core.KafkaAdmin;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

public final class LocalServices
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private static final List<String> DATABASES =
      List.of("commerce", "charging", "mediation", "billing", "insight");
  private static final Map<String, String> PASSWORDS = passwords();
  private static final PostgreSQLContainer POSTGRES = postgres();
  private static final KafkaContainer KAFKA =
      new KafkaContainer(PinnedImages.named("KAFKA", "apache/kafka"))
          .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
          .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m");

  static {
    Startables.deepStart(POSTGRES, KAFKA).join();
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    TestPropertyValues.of(PASSWORDS)
        .and("POSTGRES_ADDRESS=" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432))
        .and("KAFKA_ADDRESS=" + KAFKA.getBootstrapServers())
        .applyTo(context);
  }

  public static void pauseKafka() {
    pause(KAFKA);
  }

  public static void pausePostgres() {
    pause(POSTGRES);
  }

  public static void resumeAll() {
    Stream.of(POSTGRES, KAFKA)
        .filter(container -> container.getCurrentContainerInfo().getState().getPaused())
        .forEach(
            container ->
                container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec());
  }

  public static void deleteTopic(KafkaAdmin kafkaAdmin, String topic) {
    try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
      admin.deleteTopics(List.of(topic)).all().toCompletionStage().toCompletableFuture().join();
    }
  }

  private static void pause(GenericContainer<?> container) {
    container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
  }

  private static PostgreSQLContainer postgres() {
    Path init = PinnedImages.REPOSITORY.resolve("deploy/compose/postgres/init.sh");
    PostgreSQLContainer container =
        new PostgreSQLContainer(PinnedImages.named("POSTGRES", "postgres"))
            .withUsername("postgres")
            .withDatabaseName("postgres")
            .withPassword(UUID.randomUUID().toString())
            .withCopyFileToContainer(
                MountableFile.forHostPath(init), "/docker-entrypoint-initdb.d/init.sh");
    PASSWORDS.forEach(
        (name, password) ->
            container.withCopyToContainer(Transferable.of(password), "/run/secrets/" + name));
    return container;
  }

  private static Map<String, String> passwords() {
    Map<String, String> passwords = new LinkedHashMap<>();
    for (String database : DATABASES) {
      passwords.put("postgres_" + database + "_owner", UUID.randomUUID().toString());
      passwords.put("postgres_" + database + "_app", UUID.randomUUID().toString());
    }
    return passwords;
  }
}
