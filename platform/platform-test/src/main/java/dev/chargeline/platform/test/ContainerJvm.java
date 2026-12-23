package dev.chargeline.platform.test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;

public final class ContainerJvm implements AutoCloseable {

  private static final long MEMORY_OF_THE_STACK = 640L * 1024 * 1024;
  private static final Path LIBRARIES =
      Path.of(System.getProperty("user.home"), ".m2", "repository");

  private final GenericContainer<?> container;

  private ContainerJvm(GenericContainer<?> container) {
    this.container = container;
  }

  static ContainerJvm start(
      Class<?> main,
      Network network,
      Path writable,
      Map<String, String> environment,
      List<String> arguments) {
    Path folder = writable.toAbsolutePath();
    String repository = PinnedImages.REPOSITORY.toString();
    GenericContainer<?> container =
        new GenericContainer<>(PinnedImages.named("JRE", "eclipse-temurin"))
            .withNetwork(network)
            .withEnv(environment)
            .withFileSystemBind(LIBRARIES.toString(), LIBRARIES.toString(), BindMode.READ_ONLY)
            .withFileSystemBind(repository, repository, BindMode.READ_ONLY)
            .withFileSystemBind(folder.toString(), folder.toString(), BindMode.READ_WRITE)
            .withWorkingDirectory(folder.toString())
            .withCreateContainerCmdModifier(
                command -> command.getHostConfig().withMemory(MEMORY_OF_THE_STACK))
            .withCommand(ChildJvm.command("java", main, arguments).toArray(String[]::new));
    container.start();
    return new ContainerJvm(container);
  }

  public long exitCodeWithin(Duration limit) {
    long deadline = System.nanoTime() + limit.toNanos();
    while (container.getCurrentContainerInfo().getState().getRunning()) {
      if (System.nanoTime() > deadline) {
        throw new IllegalStateException("still running after " + limit);
      }
      LockSupport.parkNanos(100_000_000);
    }
    return container.getCurrentContainerInfo().getState().getExitCodeLong();
  }

  public String log() {
    return container.getLogs();
  }

  public void kill() {
    container.getDockerClient().killContainerCmd(container.getContainerId()).exec();
  }

  @Override
  public void close() {
    container.stop();
  }
}
