package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Line;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NetworkTenantIT extends DrivenCase {

  @Test
  void everyOperatorHasANetworkOfItsOwn() throws Exception {
    Answer ours = line();
    UUID larkfield = operator;
    TestNetwork here = network;

    operator = newOperator();
    miraWantsALine();
    aHundredNumbers();
    Answer theirs = line();

    assertThat(here.active()).extracting(Line::lineRef).containsExactly(UUID.fromString(ours.id()));
    assertThat(network.active())
        .extracting(Line::lineRef)
        .containsExactly(UUID.fromString(theirs.id()));
    assertThat(status(larkfield, network.received().getFirst().commandId())).isEqualTo(404);
    assertThat(status(operator, network.received().getFirst().commandId())).isEqualTo(200);
  }

  private static int status(UUID operator, String command) throws Exception {
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client
          .send(
              HttpRequest.newBuilder(
                      URI.create(
                          TestNetwork.address() + "/network/" + operator + "/commands/" + command))
                  .build(),
              BodyHandlers.discarding())
          .statusCode();
    }
  }
}
