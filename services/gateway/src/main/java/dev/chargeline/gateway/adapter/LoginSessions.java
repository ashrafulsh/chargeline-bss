package dev.chargeline.gateway.adapter;

import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnectionCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;

@Component
class LoginSessions implements ApplicationRunner {

  static final Duration LONGEST_LOGIN = Duration.ofHours(8);

  private static final Logger LOG = LoggerFactory.getLogger(LoginSessions.class);

  private final StringRedisTemplate redis;
  private final SessionRepository<?> sessions;

  LoginSessions(StringRedisTemplate redis, SessionRepository<?> sessions) {
    this.redis = redis;
    this.sessions = sessions;
  }

  @Override
  public void run(ApplicationArguments arguments) {
    try {
      redis.execute((RedisCallback<String>) RedisConnectionCommands::ping);
    } catch (DataAccessException outage) {
      LOG.warn("the session store does not answer at the start: {}", outage.getMessage());
    }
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
