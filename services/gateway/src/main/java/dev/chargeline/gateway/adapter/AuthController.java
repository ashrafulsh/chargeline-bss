package dev.chargeline.gateway.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.NONE)
class AuthController {

  private final MeterRegistry metrics;

  AuthController(MeterRegistry metrics) {
    this.metrics = metrics;
  }

  @GetMapping("/auth/me")
  Person me(@AuthenticationPrincipal OidcUser user) {
    return new Person(user.getSubject(), user.getFullName());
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

  record Person(String id, String name) {}
}
