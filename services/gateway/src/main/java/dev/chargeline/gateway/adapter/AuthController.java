package dev.chargeline.gateway.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@TenantSource(Kind.NONE)
class AuthController {

  private final MeterRegistry metrics;

  AuthController(MeterRegistry metrics) {
    this.metrics = metrics;
  }

  @GetMapping("/auth/me")
  Person me(@AuthenticationPrincipal OidcUser user) {
    return new Person(user.getFullName());
  }

  @GetMapping(LoginStart.PATH)
  ResponseEntity<Void> loginCannotStart(
      @RequestAttribute(LoginStart.REFUSAL) String reason,
      @RequestParam(name = "return", required = false) String asked) {
    metrics.counter("cl.login", "result", reason).increment();
    String page = ReturnPath.of(asked);
    UriComponentsBuilder login =
        UriComponentsBuilder.fromPath("/login").queryParam("reason", reason);
    if (!page.equals(ReturnPath.START)) {
      login.queryParam("return", "{page}");
    }
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(login.encode().build(Map.of("page", page)))
        .build();
  }

  record Person(String name) {}
}
