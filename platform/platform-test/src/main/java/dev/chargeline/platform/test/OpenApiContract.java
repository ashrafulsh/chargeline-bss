package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.ToStringConsumer;
import org.testcontainers.containers.startupcheck.IndefiniteWaitOneShotStartupCheckStrategy;
import org.testcontainers.utility.MountableFile;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class OpenApiContract {

  private static final String CONTRACT = "/contract.yaml";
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

  protected String token() {
    return LocalServices.identity().staff(TestIdentity.LARKFIELD, "tenant-admin");
  }

  private GenericContainer<?> schemathesis(ToStringConsumer output) {
    return new GenericContainer<>(PinnedImages.named("SCHEMATHESIS", "schemathesis/schemathesis"))
        .withCopyFileToContainer(
            MountableFile.forHostPath(
                PinnedImages.REPOSITORY.resolve("contracts/openapi/" + service + ".yaml")),
            CONTRACT)
        .withExtraHost(HOST, "host-gateway")
        .withCommand(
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
}
