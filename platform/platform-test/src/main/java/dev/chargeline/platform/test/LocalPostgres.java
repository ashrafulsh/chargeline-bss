package dev.chargeline.platform.test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

public final class LocalPostgres implements AutoCloseable {

  private static final List<String> DATABASES =
      List.of("commerce", "charging", "mediation", "billing", "insight");
  private static final long MEMORY_OF_THE_STACK = 768L * 1024 * 1024;

  private static final String ALIAS = "postgres";

  private final Map<String, String> passwords = passwords();
  private final PostgreSQLContainer container;

  private LocalPostgres(PostgreSQLContainer container) {
    this.container = container;
    Path init = PinnedImages.REPOSITORY.resolve("deploy/compose/postgres/init.sh");
    container
        .withUsername("postgres")
        .withDatabaseName("postgres")
        .withPassword(UUID.randomUUID().toString())
        .withCopyFileToContainer(
            MountableFile.forHostPath(init), "/docker-entrypoint-initdb.d/init.sh");
    passwords.forEach(
        (name, password) ->
            container.withCopyToContainer(Transferable.of(password), "/run/secrets/" + name));
  }

  static LocalPostgres disposable() {
    PostgreSQLContainer container = image();
    container.setPortBindings(List.of("127.0.0.1::5432"));
    container.withCommand("postgres", "-c", "max_connections=500", "-c", "fsync=off");
    return new LocalPostgres(container);
  }

  public static LocalPostgres durable() {
    PostgreSQLContainer container = image();
    container.setPortBindings(List.of("127.0.0.1:" + freePort() + ":5432"));
    container
        .withNetwork(Network.newNetwork())
        .withNetworkAliases(ALIAS)
        .withSharedMemorySize(128L * 1024 * 1024)
        .withCreateContainerCmdModifier(
            command -> command.getHostConfig().withMemory(MEMORY_OF_THE_STACK))
        .withCommand(
            "postgres",
            "-c",
            "shared_buffers=192MB",
            "-c",
            "max_connections=200",
            "-c",
            "fsync=off");
    LocalPostgres postgres = new LocalPostgres(container);
    container.start();
    return postgres;
  }

  public String url(String database) {
    return "jdbc:postgresql://" + address() + "/" + database;
  }

  public ContainerJvm startBeside(
      Class<?> main, Path writable, Map<String, String> environment, List<String> arguments) {
    return ContainerJvm.start(main, container.getNetwork(), writable, environment, arguments);
  }

  public String urlFromBeside(String database) {
    return "jdbc:postgresql://" + ALIAS + ":5432/" + database;
  }

  public String password(String role) {
    return passwords.get("postgres_" + role);
  }

  public String superuserPassword() {
    return container.getPassword();
  }

  public String containerId() {
    return container.getContainerId();
  }

  public void kill() {
    container.getDockerClient().killContainerCmd(container.getContainerId()).exec();
  }

  public void startAgain() {
    container.getDockerClient().startContainerCmd(container.getContainerId()).exec();
  }

  @Override
  public void close() {
    container.stop();
    if (container.getNetwork() != null) {
      container.getNetwork().close();
    }
  }

  Map<String, String> passwordsByName() {
    return passwords;
  }

  String address() {
    return container.getHost() + ":" + container.getMappedPort(5432);
  }

  PostgreSQLContainer container() {
    return container;
  }

  private static PostgreSQLContainer image() {
    return new PostgreSQLContainer(PinnedImages.named("POSTGRES", "postgres"));
  }

  static int freePort() {
    for (int attempt = 0; attempt < 100; attempt++) {
      int port = ThreadLocalRandom.current().nextInt(22_000, 32_000);
      try (ServerSocket socket = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
        return socket.getLocalPort();
      } catch (IOException taken) {
        continue;
      }
    }
    throw new IllegalStateException("no free port between 22000 and 32000");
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
