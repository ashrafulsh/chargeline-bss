package dev.chargeline.platform.test;

import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;

final class Pauses {

  private Pauses() {}

  static void pause(GenericContainer<?> container) {
    container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
  }

  static void resume(GenericContainer<?>... containers) {
    Stream.of(containers)
        .filter(container -> container.getCurrentContainerInfo().getState().getPaused())
        .forEach(
            container ->
                container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec());
  }
}
