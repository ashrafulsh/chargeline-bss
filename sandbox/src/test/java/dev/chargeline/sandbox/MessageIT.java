package dev.chargeline.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class MessageIT {

  private static final JsonMapper JSON = JsonMapper.shared();

  @TempDir private Path folder;
  private ServletWebServerApplicationContext sandbox;
  private RestClient client;

  @BeforeEach
  void aSandbox() {
    sandbox =
        (ServletWebServerApplicationContext)
            SpringApplication.run(
                SandboxApplication.class, "--server.port=0", "--chargeline.sandbox.data=" + folder);
    client =
        RestClient.create("http://127.0.0.1:" + sandbox.getWebServer().getPort() + "/messages");
  }

  @AfterEach
  void isOver() {
    sandbox.close();
  }

  @Test
  void theSameMessageIsDeliveredOnce() {
    ObjectNode message = message("mira@example.test", "Hello");

    ResponseEntity<String> first = send(message);
    ResponseEntity<String> again = send(message);

    assertThat(first.getStatusCode().value()).isEqualTo(200);
    assertThat(again.getBody()).isEqualTo(first.getBody()).contains("reference");
    assertThat(JSON.readTree(inbox(MediaType.APPLICATION_JSON)).get("total").asInt()).isEqualTo(1);
  }

  @Test
  void someAddressesRefuseAndSomeAreAway() {
    assertThat(send(message("refused@example.test", "x")).getStatusCode().value()).isEqualTo(422);
    assertThat(send(message("down@example.test", "x")).getStatusCode().value()).isEqualTo(503);
    assertThat(send(JSON.createObjectNode()).getStatusCode().value()).isEqualTo(400);
    assertThat(JSON.readTree(inbox(MediaType.APPLICATION_JSON)).get("total").asInt()).isZero();
  }

  @Test
  void theInboxPageShowsTextAndRunsNothing() {
    send(message("mira@example.test", "<script>alert(1)</script>"));

    assertThat(inbox(MediaType.TEXT_HTML))
        .contains("mira@example.test", "&lt;script&gt;alert(1)&lt;/script&gt;")
        .doesNotContain("<script>");
  }

  private static ObjectNode message(String to, String body) {
    return JSON.createObjectNode()
        .put("id", UUID.randomUUID().toString())
        .put("channel", "EMAIL")
        .put("to", to)
        .put("subject", "A subject")
        .put("body", body);
  }

  private String inbox(MediaType type) {
    return client.get().accept(type).retrieve().body(String.class);
  }

  private ResponseEntity<String> send(ObjectNode message) {
    return client
        .post()
        .contentType(MediaType.APPLICATION_JSON)
        .body(message.toString())
        .retrieve()
        .onStatus(status -> status.isError(), (request, answer) -> {})
        .toEntity(String.class);
  }
}
