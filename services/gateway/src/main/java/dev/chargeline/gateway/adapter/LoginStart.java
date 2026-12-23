package dev.chargeline.gateway.adapter;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.WebUtils;

final class LoginStart implements OAuth2AuthorizationRequestResolver {

  static final String PATH = "/auth/login";
  static final String RETURN_PATH = "cl.return";
  static final String REFUSAL = "cl.refusal";

  private static final String ASK = "__Host-cl-ask";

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
    OAuth2AuthorizationRequest login = resolve(request, keycloak.client().getRegistrationId());
    return WebUtils.getCookie(request, ASK) == null
        ? login
        : OAuth2AuthorizationRequest.from(login)
            .additionalParameters(extra -> extra.put("prompt", "login"))
            .build();
  }

  @Override
  public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registration) {
    return requests.resolve(request, registration);
  }

  static String askForPassword(Duration howLong) {
    return ResponseCookie.from(ASK, "1")
        .path("/")
        .secure(true)
        .httpOnly(true)
        .sameSite("Lax")
        .maxAge(howLong)
        .build()
        .toString();
  }

  static String pageWithReason(String reason, String page) {
    UriComponentsBuilder login =
        UriComponentsBuilder.fromPath("/login").queryParam("reason", reason);
    if (page != null && !page.equals(ReturnPath.START)) {
      login.queryParam("return", "{page}");
    }
    return login.encode().build(Map.of("page", Objects.requireNonNullElse(page, ""))).toString();
  }

  private static OAuth2AuthorizationRequest refused(HttpServletRequest request, String reason) {
    request.setAttribute(REFUSAL, reason);
    return null;
  }
}
