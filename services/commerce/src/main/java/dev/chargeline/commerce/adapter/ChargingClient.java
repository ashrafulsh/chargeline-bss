package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.Charging;
import dev.chargeline.platform.core.TenantContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class ChargingClient implements Charging {

  private static final Duration TO_CONNECT = Duration.ofSeconds(1);
  private static final String PROBLEM = "urn:chargeline:problem:";

  private record Answer(int status, String problem) {}

  private final RestClient charging;

  ChargingClient(
      RestClient.Builder client,
      @Value("${chargeline.commerce.charging}") URI address,
      @Value("${chargeline.commerce.charging-patience}") Duration patience,
      ClientRegistrationRepository registrations,
      OAuth2AuthorizedClientService tokens) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TO_CONNECT).build());
    requests.setReadTimeout(patience);
    charging =
        client
            .requestFactory(requests)
            .baseUrl(address + "/internal")
            .requestInterceptor(ServiceLogin.as("charging", requests, registrations, tokens))
            .build();
  }

  @Override
  public Optional<String> refusalOf(Purchase purchase) {
    Answer answer =
        post(
            "/{operator}/purchases",
            Map.of(
                "orderItemId", purchase.item(),
                "accountId", purchase.account(),
                "subscriptionId", purchase.line(),
                "offeringVersionId", purchase.offer()),
            TenantContext.require());
    if (answer.status() == HttpStatus.CREATED.value()) {
      return Optional.empty();
    }
    if (answer.status() == HttpStatus.CONFLICT.value()
        && answer.problem() != null
        && REFUSALS.contains(answer.problem())) {
      return Optional.of(answer.problem());
    }
    throw notUnderstood(answer);
  }

  @Override
  public void giveBack(Purchase purchase) {
    Answer answer =
        post(
            "/{operator}/purchases/{item}/cancel",
            Map.of("accountId", purchase.account(), "subscriptionId", purchase.line()),
            TenantContext.require(),
            purchase.item());
    if (answer.status() != HttpStatus.OK.value()) {
      throw notUnderstood(answer);
    }
  }

  private Answer post(String path, Map<String, ?> body, Object... parts) {
    try {
      return charging
          .post()
          .uri(path, parts)
          .body(body)
          .exchange(
              (request, response) -> {
                int status = response.getStatusCode().value();
                return new Answer(
                    status,
                    status == HttpStatus.CONFLICT.value()
                        ? codeOf(response.bodyTo(ProblemDetail.class))
                        : null);
              });
    } catch (RestClientException | OAuth2AuthorizationException failed) {
      throw new Silent("Charging gives no answer.", failed);
    }
  }

  private static String codeOf(ProblemDetail problem) {
    return problem == null || problem.getType() == null
        ? null
        : problem.getType().toString().replace(PROBLEM, "");
  }

  private static Silent notUnderstood(Answer answer) {
    return new Silent(
        "Charging answered with status "
            + answer.status()
            + (answer.problem() == null ? "." : " " + answer.problem() + "."),
        null);
  }
}
