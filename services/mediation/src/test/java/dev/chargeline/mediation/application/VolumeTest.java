package dev.chargeline.mediation.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VolumeTest {

  @TempDir private Path root;

  @Test
  void whatADeadUploadLeftIsRemovedAtTheStart() throws IOException {
    Path operator = Files.createDirectory(root.resolve("0197a000-0000-7000-8000-000000000001"));
    Path kept = file(operator.resolve("ab".repeat(32)), 2);
    Path running = file(operator.resolve("incoming-1.part"), 0);
    Path dead = file(operator.resolve("incoming-2.part"), 2);
    Path deadForm = file(root.resolve("upload_1_00000001.tmp"), 2);

    new Volume(root);

    assertThat(kept).exists();
    assertThat(running).exists();
    assertThat(dead).doesNotExist();
    assertThat(deadForm).doesNotExist();
  }

  private static Path file(Path path, int hoursAgo) throws IOException {
    Files.writeString(path, "x");
    return Files.setLastModifiedTime(
        path, FileTime.from(Instant.now().minus(Duration.ofHours(hoursAgo))));
  }
}
