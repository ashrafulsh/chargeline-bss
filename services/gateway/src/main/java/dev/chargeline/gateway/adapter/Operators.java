package dev.chargeline.gateway.adapter;

import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class Operators {

  private static final Logger LOG = LoggerFactory.getLogger(Operators.class);
  private static final String OPERATOR = "cl.operator";

  private final RestClient commerce;

  Operators(RestClient.Builder clients, GatewaySettings settings) {
    commerce = clients.baseUrl(settings.commerce()).build();
  }

  Operator of(HttpSession session, String authorization) {
    if (session.getAttribute(OPERATOR) instanceof Operator known) {
      return known;
    }
    Operator found = ask(authorization);
    session.setAttribute(OPERATOR, found);
    return found;
  }

  private Operator ask(String authorization) {
    try {
      return commerce
          .get()
          .uri("/api/commerce/v1/tenant")
          .header(HttpHeaders.AUTHORIZATION, authorization)
          .retrieve()
          .requiredBody(Operator.class);
    } catch (HttpClientErrorException.Forbidden closed) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN, "tenant.not-active", "This operator is not active.");
    } catch (RestClientException outage) {
      LOG.warn("the operator of a person cannot be read: {}", outage.getClass().getSimpleName());
      throw Problems.serviceUnavailable();
    }
  }

  record Operator(String slug, String name, String currency, String zone) implements Serializable {}
}
