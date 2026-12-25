package dev.chargeline.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

class NetworkIT {

  private static final UUID LARKFIELD = new UUID(7, 1);
  private static final UUID QUILLON = new UUID(7, 2);

  private record Reply(int status, String body) {}

  @TempDir private Path folder;

  @Test
  void eachOperatorHasANetworkOfItsOwn() {
    try (var sandbox = started()) {
      UUID line = UUID.randomUUID();
      assertThat(send(sandbox, LARKFIELD, activate("one", line, 1, "+9995550301")).status())
          .isEqualTo(200);
      assertThat(get(sandbox, LARKFIELD, "subscribers/" + line).body())
          .contains("\"state\":\"ACTIVE\"", "\"lineSeq\":1");
      assertThat(get(sandbox, QUILLON, "subscribers/" + line).status()).isEqualTo(404);
      assertThat(get(sandbox, QUILLON, "commands/one").status()).isEqualTo(404);
      assertThat(get(sandbox, QUILLON, "subscribers").body()).isEqualTo("{\"items\":[]}");
      UUID theirs = UUID.randomUUID();
      assertThat(send(sandbox, QUILLON, activate("one", theirs, 1, "+9995550301")).status())
          .isEqualTo(200);
      assertThat(get(sandbox, LARKFIELD, "subscribers").body())
          .contains(line.toString())
          .doesNotContain(theirs.toString());
    }
  }

  @Test
  void anAnswerThatWasLostIsFoundByItsId() {
    try (var sandbox = started()) {
      UUID line = UUID.randomUUID();
      String command = activate("lost", line, 1, "+9995550397");
      assertThat(send(sandbox, LARKFIELD, command).status()).isEqualTo(504);
      assertThat(get(sandbox, LARKFIELD, "commands/lost").body()).contains("\"code\":\"DONE\"");
      assertThat(send(sandbox, LARKFIELD, command).status()).isEqualTo(200);
      assertThat(get(sandbox, LARKFIELD, "subscribers/" + line).body()).contains("\"lineSeq\":1");
    }
  }

  @Test
  void twoTimesNothingHappensAndTheThirdTimeItWorks() {
    try (var sandbox = started()) {
      String command = activate("slow", UUID.randomUUID(), 1, "+9995550398");
      assertThat(send(sandbox, LARKFIELD, command).status()).isEqualTo(504);
      assertThat(get(sandbox, LARKFIELD, "commands/slow").status()).isEqualTo(404);
      assertThat(send(sandbox, LARKFIELD, command).status()).isEqualTo(504);
      assertThat(send(sandbox, LARKFIELD, command).status()).isEqualTo(200);
    }
  }

  @Test
  void aRefusalHasItsCode() {
    try (var sandbox = started()) {
      Reply refused = send(sandbox, LARKFIELD, activate("no", UUID.randomUUID(), 1, "+9995550399"));
      assertThat(refused.status()).isEqualTo(409);
      assertThat(refused.body()).contains("NET-409-NUMBER");
      assertThat(send(sandbox, LARKFIELD, "{\"commandId\":\"half\"}").status()).isEqualTo(400);
    }
  }

  @Test
  void aRestartForgetsNothingAlsoWhenTheLastLineWasCutOff() throws Exception {
    UUID line = UUID.randomUUID();
    try (var sandbox = started()) {
      send(sandbox, LARKFIELD, activate("one", line, 4, "+9995550301"));
    }
    Files.writeString(
        folder.resolve("network-" + LARKFIELD + ".jsonl"),
        "\n{\"command\":{\"commandId\":\"tw",
        StandardOpenOption.APPEND);
    try (var sandbox = started()) {
      assertThat(get(sandbox, LARKFIELD, "commands/one").body()).contains("DONE");
      assertThat(send(sandbox, LARKFIELD, activate("two", line, 4, "+9995550301")).body())
          .contains("NET-409-OLDER");
      assertThat(send(sandbox, LARKFIELD, activate("three", line, 5, "+9995550301")).status())
          .isEqualTo(200);
    }
    try (var sandbox = started()) {
      assertThat(get(sandbox, LARKFIELD, "commands/three").body()).contains("DONE");
    }
  }

  private ServletWebServerApplicationContext started() {
    return (ServletWebServerApplicationContext)
        SpringApplication.run(
            SandboxApplication.class,
            "--server.port=0",
            "--chargeline.sandbox.data=" + folder,
            "--chargeline.sandbox.silence=50ms");
  }

  private static String activate(String id, UUID line, long seq, String number) {
    return """
        {"commandId":"%s","lineRef":"%s","lineSeq":%d,"kind":"ACTIVATE","supi":"imsi-9990100%s",
         "msisdn":"%s","profile":"MB-100","barred":"NONE","emergencyAlwaysAllowed":true}
        """
        .formatted(id, line, seq, number.substring(5), number);
  }

  private static Reply send(
      ServletWebServerApplicationContext sandbox, UUID operator, String command) {
    return client(sandbox)
        .post()
        .uri("/network/{operator}/commands", operator)
        .contentType(MediaType.APPLICATION_JSON)
        .body(command)
        .exchange(
            (request, answer) ->
                new Reply(
                    answer.getStatusCode().value(), new String(answer.getBody().readAllBytes())));
  }

  private static Reply get(ServletWebServerApplicationContext sandbox, UUID operator, String path) {
    return client(sandbox)
        .get()
        .uri("/network/" + operator + "/" + path)
        .exchange(
            (request, answer) ->
                new Reply(
                    answer.getStatusCode().value(), new String(answer.getBody().readAllBytes())));
  }

  private static RestClient client(ServletWebServerApplicationContext sandbox) {
    return RestClient.create("http://127.0.0.1:" + sandbox.getWebServer().getPort());
  }
}
