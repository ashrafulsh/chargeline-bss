package dev.chargeline.platform.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testcontainers.utility.DockerImageName;

public final class PinnedImages {

  public static final Path REPOSITORY = repository(Path.of("").toAbsolutePath());

  private PinnedImages() {}

  static DockerImageName named(String name, String substituteFor) {
    String key = name + "_IMAGE=";
    try (var lines = Files.lines(REPOSITORY.resolve("deploy/compose/images.env"))) {
      return DockerImageName.parse(
              lines
                  .filter(line -> line.startsWith(key))
                  .map(line -> line.substring(key.length()))
                  .findFirst()
                  .orElseThrow(() -> new IllegalArgumentException("no pinned image for " + name)))
          .asCompatibleSubstituteFor(substituteFor);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  private static Path repository(Path folder) {
    return Files.isDirectory(folder.resolve("deploy/compose"))
        ? folder
        : repository(folder.getParent());
  }
}
