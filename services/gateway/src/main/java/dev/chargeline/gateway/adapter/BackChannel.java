package dev.chargeline.gateway.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.NONE)
class BackChannel {

  private static final Logger LOG = LoggerFactory.getLogger(BackChannel.class);

  static final String PATH = "/auth/backchannel-logout";

  private final Keycloak keycloak;
  private final LoginSessions sessions;

  BackChannel(Keycloak keycloak, LoginSessions sessions) {
    this.keycloak = keycloak;
    this.sessions = sessions;
  }

  @PostMapping(PATH)
  void end(@RequestParam("logout_token") String token) {
    try {
      sessions.end(keycloak.logoutToken(token).getClaimAsString("sid"));
    } catch (BadJwtException forged) {
      LOG.warn("a logout message was refused: {}", forged.getMessage());
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "logout.invalid", "This logout message is not valid.");
    }
  }
}
