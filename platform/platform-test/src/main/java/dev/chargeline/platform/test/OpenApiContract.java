package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.ToStringConsumer;
import org.testcontainers.containers.startupcheck.IndefiniteWaitOneShotStartupCheckStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class OpenApiContract {

  private static final String CONTRACT = "/contract.yaml";
  private static final String EVERY_SERVICE =
      "enum: [commerce, charging, mediation, billing, insight]";
  private static final String SETTINGS = "/schemathesis.toml";
  private static final String HOST = "host.docker.internal";

  @LocalServerPort private int port;

  @Value("${spring.application.name}")
  private String service;

  @Test
  void answersFollowTheContract() {
    ToStringConsumer output = new ToStringConsumer();
    try (GenericContainer<?> schemathesis = schemathesis(output)) {
      schemathesis.start();
      assertThat(schemathesis.getCurrentContainerInfo().getState().getExitCodeLong())
          .as(output.toUtf8String())
          .isZero();
    } catch (RuntimeException failedRun) {
      throw new AssertionError(output.toUtf8String(), failedRun);
    }
  }

  protected String contract() {
    return service;
  }

  protected String token() {
    return LocalServices.identity().staff(TestIdentity.LARKFIELD, "tenant-admin");
  }

  private GenericContainer<?> schemathesis(ToStringConsumer output) {
    return new GenericContainer<>(PinnedImages.named("SCHEMATHESIS", "schemathesis/schemathesis"))
        .withCopyToContainer(Transferable.of(contractOfThisService()), CONTRACT)
        .withCopyFileToContainer(
            MountableFile.forHostPath(
                PinnedImages.REPOSITORY.resolve("contracts/openapi/schemathesis.toml")),
            SETTINGS)
        .withExtraHost(HOST, "host-gateway")
        .withCommand(
            "--config-file=" + SETTINGS,
            "run",
            CONTRACT,
            "--url=http://" + HOST + ":" + port,
            "--header=Authorization: Bearer " + token(),
            "--checks=all",
            "--max-examples=100",
            "--seed=1",
            "--no-color")
        .withLogConsumer(output)
        .withStartupAttempts(1)
        .withStartupTimeout(Duration.ofMinutes(3))
        .withStartupCheckStrategy(new IndefiniteWaitOneShotStartupCheckStrategy());
  }

  private String contractOfThisService() {
    try {
      return Files.readString(
              PinnedImages.REPOSITORY.resolve("contracts/openapi/" + contract() + ".yaml"))
          .replace(EVERY_SERVICE, "enum: [" + service + "]");
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
