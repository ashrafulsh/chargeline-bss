package dev.chargeline.gateway.adapter;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import dev.chargeline.gateway.adapter.Operators.Operator;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.text.ParseException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.NONE)
class AuthController {

  private final MeterRegistry metrics;
  private final Operators operators;

  AuthController(MeterRegistry metrics, Operators operators) {
    this.metrics = metrics;
    this.operators = operators;
    Stream.of("sessions", "unavailable")
        .forEach(reason -> metrics.counter("cl.login", "result", reason));
  }

  @GetMapping("/auth/me")
  Person me(
      @AuthenticationPrincipal OidcUser user,
      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
      HttpSession session)
      throws ParseException {
    JWTClaimsSet token =
        JWTParser.parse(authorization.substring("Bearer ".length())).getJWTClaimsSet();
    List<String> roles =
        Objects.requireNonNullElse(token.getStringListClaim("roles"), List.<String>of());
    boolean works = token.getClaim("tenant_id") != null;
    return new Person(
        user.getSubject(),
        token.getStringClaim("preferred_username"),
        user.getFullName(),
        works ? operators.of(session, authorization) : null,
        roles,
        Permission.codesOf(roles));
  }

  @GetMapping(LoginStart.PATH)
  ResponseEntity<Void> loginCannotStart(
      @RequestAttribute(LoginStart.REFUSAL) String reason,
      @RequestParam(name = "return", required = false) String asked) {
    metrics.counter("cl.login", "result", reason).increment();
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(URI.create(LoginStart.pageWithReason(reason, ReturnPath.of(asked))))
        .build();
  }

  record Person(
      String id,
      String username,
      String name,
      Operator tenant,
      List<String> roles,
      List<String> permissions) {}
}
