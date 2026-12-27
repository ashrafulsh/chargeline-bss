package dev.chargeline.platform.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

final class ProvenTokens implements JwtDecoder {

  private record Proven(Jwt token, Instant until) {}

  static final int MOST = 2_000;

  private static final Duration TRUSTED = Duration.ofMinutes(1);

  private final JwtDecoder signatures;
  private final OAuth2TokenValidator<Jwt> claims;
  private final Clock clock;
  private final Map<String, Proven> proven =
      Collections.synchronizedMap(
          new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Proven> eldest) {
              return size() > MOST;
            }
          });

  ProvenTokens(JwtDecoder signatures, OAuth2TokenValidator<Jwt> claims, Clock clock) {
    this.signatures = signatures;
    this.claims = claims;
    this.clock = clock;
  }

  @Override
  public Jwt decode(String token) {
    Proven known = proven.get(token);
    if (known != null
        && clock.instant().isBefore(known.until())
        && !claims.validate(known.token()).hasErrors()) {
      return known.token();
    }
    proven.remove(token);
    Jwt read = signatures.decode(token);
    proven.put(token, new Proven(read, clock.instant().plus(TRUSTED)));
    return read;
  }
}
