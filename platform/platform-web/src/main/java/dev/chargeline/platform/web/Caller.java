package dev.chargeline.platform.web;

import java.util.Optional;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

public record Caller(String id, Kind kind, String role, String address, String customer) {

  public enum Kind {
    USER,
    SERVICE,
    NETWORK
  }

  static final String PLATFORM_ROLE = "platform-admin";

  private static final int LONGEST_NAME = 80;
  private static final String CUSTOMER = "customer_id";
  private static final String ROLE = Caller.class.getName() + ".role";

  public static Optional<Caller> current() {
    if (!(SecurityContextHolder.getContext().getAuthentication()
            instanceof JwtAuthenticationToken signedIn)
        || !(RequestContextHolder.getRequestAttributes()
            instanceof ServletRequestAttributes request)) {
      return Optional.empty();
    }
    Jwt token = signedIn.getToken();
    String role = (String) request.getAttribute(ROLE, RequestAttributes.SCOPE_REQUEST);
    boolean person =
        token.hasClaim("tenant_id") || Permissions.rolesOf(token).contains(PLATFORM_ROLE);
    return Optional.of(
        new Caller(
            nameOf(token, person),
            person ? Kind.USER : Kind.SERVICE,
            role,
            request.getRequest().getRemoteAddr(),
            token.getClaimAsString(CUSTOMER)));
  }

  static void actsAs(String role) {
    RequestContextHolder.currentRequestAttributes()
        .setAttribute(ROLE, role, RequestAttributes.SCOPE_REQUEST);
  }

  private static String nameOf(Jwt token, boolean person) {
    String name = token.getClaimAsString(person ? "preferred_username" : "azp");
    return name == null || name.length() > LONGEST_NAME || token.hasClaim(CUSTOMER)
        ? token.getSubject()
        : name;
  }
}
