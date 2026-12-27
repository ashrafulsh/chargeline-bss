package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.MessageSink;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

@Component
class MessageClient implements MessageSink {

  private static final Duration TO_CONNECT = Duration.ofSeconds(1);
  private static final int LONGEST_REFERENCE = 100;
  private static final Set<Integer> ABOUT_THE_MESSAGE = Set.of(400, 413, 422);

  private record Accepted(String reference) {}

  private final RestClient provider;

  MessageClient(
      RestClient.Builder client,
      @Value("${chargeline.notifications.provider}") URI address,
      @Value("${chargeline.notifications.patience}") Duration patience) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TO_CONNECT).build());
    requests.setReadTimeout(patience);
    provider = client.requestFactory(requests).baseUrl(address.toString()).build();
  }

  @Override
  public String send(Letter letter) {
    try {
      return provider
          .post()
          .uri("/messages")
          .body(letter)
          .exchange((request, response) -> reference(response));
    } catch (RestClientException failed) {
      throw new Unheard("The provider gives no answer.", failed);
    }
  }

  private static String reference(ConvertibleClientHttpResponse response) throws IOException {
    int status = response.getStatusCode().value();
    if (ABOUT_THE_MESSAGE.contains(status)) {
      throw new Refused("The provider refused it with status " + status + ".");
    }
    if (!response.getStatusCode().is2xxSuccessful()) {
      throw new Unheard("The provider answered with status " + status + ".", null);
    }
    Accepted accepted = response.bodyTo(Accepted.class);
    String reference = accepted == null ? null : accepted.reference();
    return reference == null || reference.length() <= LONGEST_REFERENCE
        ? reference
        : reference.substring(0, LONGEST_REFERENCE);
  }
}
