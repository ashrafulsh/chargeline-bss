package dev.chargeline.platform.web;

import dev.chargeline.platform.core.Permission;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.ErrorResponseException;

public final class Permissions {

  private final MeterRegistry metrics;

  Permissions(MeterRegistry metrics) {
    this.metrics = metrics;
  }

  public void require(Permission permission) {
    require(permission, false);
  }

  void require(Permission permission, boolean partToo) {
    List<String> roles = rolesOf(token());
    Optional<String> role =
        roles.stream()
            .filter(held -> permission.isHeldBy(List.of(held)))
            .findFirst()
            .or(
                () ->
                    roles.stream()
                        .filter(held -> partToo && permission.isHeldForAPartBy(List.of(held)))
                        .findFirst());
    if (role.isPresent()) {
      Caller.actsAs(role.get());
      return;
    }
    metrics.counter("cl.authz.denied", "permission", permission.code()).increment();
    ProblemDetail problem =
        Problems.of(HttpStatus.FORBIDDEN, "access.denied", "Your role does not allow this.");
    problem.setProperty("permission", permission.code());
    throw new ErrorResponseException(HttpStatus.FORBIDDEN, problem, null);
  }

  static Jwt token() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken signedIn) {
      return signedIn.getToken();
    }
    throw Problems.refusal(HttpStatus.UNAUTHORIZED, "login.required", "Sign in first.");
  }

  static List<String> rolesOf(Jwt token) {
    List<String> roles = token.getClaimAsStringList("roles");
    return roles == null ? List.of() : roles;
  }
}
