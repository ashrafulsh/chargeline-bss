package dev.chargeline.gateway.adapter;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

final class LoginStart implements OAuth2AuthorizationRequestResolver {

  static final String PATH = "/auth/login";
  static final String RETURN_PATH = "cl.return";
  static final String REFUSAL = "cl.refusal";

  private final Keycloak keycloak;
  private final DefaultOAuth2AuthorizationRequestResolver requests;

  LoginStart(Keycloak keycloak) {
    this.keycloak = keycloak;
    requests =
        new DefaultOAuth2AuthorizationRequestResolver(
            new InMemoryClientRegistrationRepository(keycloak.client()));
    requests.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
  }

  @Override
  public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
    boolean asked =
        HttpMethod.GET.matches(request.getMethod()) && PATH.equals(request.getRequestURI());
    if (!asked) {
      return null;
    }
    if (!keycloak.answers()) {
      return refused(request, "unavailable");
    }
    try {
      request.getSession().setAttribute(RETURN_PATH, ReturnPath.of(request.getParameter("return")));
    } catch (DataAccessException outage) {
      return refused(request, "sessions");
    }
    return resolve(request, keycloak.client().getRegistrationId());
  }

  @Override
  public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registration) {
    return requests.resolve(request, registration);
  }

  private static OAuth2AuthorizationRequest refused(HttpServletRequest request, String reason) {
    request.setAttribute(REFUSAL, reason);
    return null;
  }
}
