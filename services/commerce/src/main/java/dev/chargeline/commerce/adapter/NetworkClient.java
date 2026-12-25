package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.Network;
import dev.chargeline.commerce.domain.NetworkAnswer;
import dev.chargeline.commerce.domain.NetworkCommand;
import dev.chargeline.platform.core.TenantContext;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

@Component
class NetworkClient implements Network {

  private static final Duration TO_CONNECT = Duration.ofSeconds(1);
  private static final Pattern CODE = Pattern.compile("DONE|NET-\\d{3}-[A-Z]{1,12}");

  private final RestClient network;

  NetworkClient(
      RestClient.Builder client,
      @Value("${chargeline.commerce.network}") URI address,
      @Value("${chargeline.commerce.network-patience}") Duration patience) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TO_CONNECT).build());
    requests.setReadTimeout(patience);
    network = client.requestFactory(requests).baseUrl(address + "/network").build();
  }

  @Override
  public Optional<NetworkAnswer> answerTo(String commandId) {
    UUID operator = TenantContext.require();
    return heard(
        commandId,
        () ->
            network
                .get()
                .uri("/{operator}/commands/{id}", operator, commandId)
                .exchange(
                    (request, response) ->
                        response.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                            ? Optional.empty()
                            : Optional.of(answer(response))));
  }

  @Override
  public NetworkAnswer send(NetworkCommand command) {
    UUID operator = TenantContext.require();
    return heard(
            command.commandId(),
            () ->
                network
                    .post()
                    .uri("/{operator}/commands", operator)
                    .body(command)
                    .exchange((request, response) -> Optional.of(answer(response))))
        .orElseThrow();
  }

  private interface Call {
    Optional<NetworkAnswer> make();
  }

  private static Optional<NetworkAnswer> heard(String commandId, Call call) {
    Optional<NetworkAnswer> answer;
    try {
      answer = call.make();
    } catch (RestClientException failed) {
      throw new Silent("The network gives no answer.", failed);
    }
    if (answer.isPresent() && !commandId.equals(answer.get().commandId())) {
      throw new Silent("The network answered to another command.", null);
    }
    return answer;
  }

  private static NetworkAnswer answer(ConvertibleClientHttpResponse response) throws IOException {
    int status = response.getStatusCode().value();
    if (status != 200 && status != 409 && status != 422) {
      throw new Silent("The network answered with status " + status + ".", null);
    }
    NetworkAnswer answer = response.bodyTo(NetworkAnswer.class);
    if (answer == null || answer.code() == null || !CODE.matcher(answer.code()).matches()) {
      throw new Silent("The network gave an answer that nobody can read.", null);
    }
    return answer;
  }
}
