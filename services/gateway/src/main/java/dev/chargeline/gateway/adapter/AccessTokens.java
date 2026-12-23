package dev.chargeline.gateway.adapter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.stereotype.Component;

@Component
class AccessTokens {

  private static final Logger LOG = LoggerFactory.getLogger(AccessTokens.class);
  private static final Duration ENDS_SOON = Duration.ofSeconds(30);

  private final OAuth2AuthorizedClientRepository store =
      new HttpSessionOAuth2AuthorizedClientRepository();
  private final Clock clock = Clock.systemUTC();
  private final Keycloak keycloak;

  AccessTokens(Keycloak keycloak) {
    this.keycloak = keycloak;
  }

  OAuth2AuthorizedClientRepository store() {
    return store;
  }

  OAuth2AuthorizedClient held(HttpServletRequest request, Authentication person) {
    return store.loadAuthorizedClient(keycloak.client().getRegistrationId(), person, request);
  }

  String current(HttpServletRequest request, HttpServletResponse response, Authentication person) {
    OAuth2AuthorizedClient held = held(request, person);
    if (held == null) {
      throw Problems.loginRequired();
    }
    Instant end = held.getAccessToken().getExpiresAt();
    if (clock.instant().plus(ENDS_SOON).isBefore(end)) {
      return held.getAccessToken().getTokenValue();
    }
    try {
      OAuth2AuthorizedClient renewed = renewed(held);
      store.saveAuthorizedClient(renewed, person, request, response);
      return renewed.getAccessToken().getTokenValue();
    } catch (OAuth2AuthorizationException refused) {
      if (OAuth2ErrorCodes.INVALID_GRANT.equals(refused.getError().getErrorCode())) {
        request.getSession().invalidate();
        throw Problems.loginRequired();
      }
      LOG.warn("an access token could not be renewed: {}", refused.getMessage());
      if (clock.instant().isBefore(end)) {
        return held.getAccessToken().getTokenValue();
      }
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "login.unavailable",
          "The login service does not answer. Try again in a moment.");
    }
  }

  private OAuth2AuthorizedClient renewed(OAuth2AuthorizedClient held) {
    OAuth2RefreshToken refresh = Objects.requireNonNull(held.getRefreshToken());
    OAuth2AccessTokenResponse answer = keycloak.renew(held.getAccessToken(), refresh);
    return new OAuth2AuthorizedClient(
        held.getClientRegistration(),
        held.getPrincipalName(),
        answer.getAccessToken(),
        Objects.requireNonNullElse(answer.getRefreshToken(), refresh));
  }
}
