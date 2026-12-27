package dev.chargeline.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

class NotifyIT {

  private static final Duration SLOWNESS = Duration.ofMillis(300);

  @TempDir private Path folder;

  @Test
  void theNetworkHearsNoticesAndCanBeSlowOrGone() {
    try (var sandbox = started()) {
      RestClient client =
          RestClient.create("http://127.0.0.1:" + sandbox.getWebServer().getPort() + "/smf");

      assertThat(notify(client, "", "REAUTHORIZATION")).isEqualTo(204);
      assertThat(notify(client, "?client=netsim-gone", "ABORT_CHARGING")).isEqualTo(404);
      long start = System.nanoTime();
      assertThat(notify(client, "?client=netsim-slow", "REAUTHORIZATION")).isEqualTo(204);
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(SLOWNESS);

      assertThat(client.get().uri("/notifications").retrieve().body(String.class))
          .containsSubsequence(
              "netsim-slow", "REAUTHORIZATION", "netsim-gone", "ABORT_CHARGING", "\"netsim\"");
    }
  }

  @Test
  void onlyTheNewestThousandAreKept() {
    try (var sandbox = started()) {
      RestClient client =
          RestClient.create("http://127.0.0.1:" + sandbox.getWebServer().getPort() + "/smf");
      for (int notice = 0; notice <= 1000; notice++) {
        notify(client, "?client=c" + notice, "REAUTHORIZATION");
      }

      assertThat(client.get().uri("/notifications").retrieve().body(String.class))
          .contains("\"c1000\"", "\"c1\"")
          .doesNotContain("\"c0\"");
    }
  }

  private static int notify(RestClient client, String query, String type) {
    return client
        .post()
        .uri("/notify" + query)
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"notificationType\":\"" + type + "\"}")
        .exchange((request, answer) -> answer.getStatusCode().value());
  }

  private ServletWebServerApplicationContext started() {
    return (ServletWebServerApplicationContext)
        SpringApplication.run(
            SandboxApplication.class,
            "--server.port=0",
            "--chargeline.sandbox.data=" + folder,
            "--chargeline.sandbox.slowness=" + SLOWNESS.toMillis() + "ms");
  }
}
