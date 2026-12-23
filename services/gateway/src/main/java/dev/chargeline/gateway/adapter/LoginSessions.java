package dev.chargeline.gateway.adapter;

import java.time.Duration;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;

@Component
class LoginSessions {

  private static final Duration LONGEST_LOGIN = Duration.ofHours(8);

  private final StringRedisTemplate redis;
  private final SessionRepository<?> sessions;

  LoginSessions(StringRedisTemplate redis, SessionRepository<?> sessions) {
    this.redis = redis;
    this.sessions = sessions;
  }

  void remember(OAuth2AuthenticationToken person, String session) {
    String key = key(((OidcUser) person.getPrincipal()).getClaimAsString("sid"));
    redis.opsForSet().add(key, session);
    redis.expire(key, LONGEST_LOGIN);
  }

  void end(String login) {
    Set<String> open = redis.opsForSet().members(key(login));
    open.forEach(sessions::deleteById);
    redis.delete(key(login));
  }

  private static String key(String login) {
    return "cl:sid:" + login;
  }
}
