package dev.chargeline.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

class ProvenTokensTest {

  private static final Instant START = Instant.parse("2026-12-26T10:00:00Z");

  private final AtomicInteger proofs = new AtomicInteger();
  private Instant now = START;
  private final Clock clock =
      new Clock() {
        @Override
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now;
        }
      };
  private final JwtDecoder tokens = new ProvenTokens(this::prove, stillValid(), clock);

  @Test
  void theSignatureOfATokenIsProvenOnceAMinute() {
    Jwt first = tokens.decode("a 300");
    now = START.plusSeconds(59);
    assertThat(tokens.decode("a 300")).isSameAs(first);
    assertThat(proofs).hasValue(1);

    now = START.plusSeconds(60);
    tokens.decode("a 300");
    assertThat(proofs).hasValue(2);
  }

  @Test
  void aProvenTokenThatEndsIsRefusedAtOnce() {
    tokens.decode("a 10");
    now = START.plusSeconds(11);
    assertThatThrownBy(() -> tokens.decode("a 10")).isInstanceOf(BadJwtException.class);
  }

  @Test
  void aRefusedTokenIsNeverRemembered() {
    for (int time = 1; time <= 3; time++) {
      assertThatThrownBy(() -> tokens.decode("forged 300")).isInstanceOf(BadJwtException.class);
      assertThat(proofs).hasValue(time);
    }
  }

  @Test
  void aTokenOneLetterOffIsAnotherToken() {
    tokens.decode("a 300");
    assertThat(tokens.decode("b 300").getTokenValue()).isEqualTo("b 300");
    assertThat(proofs).hasValue(2);
  }

  @Test
  void theOldestTokensLeaveWhenThereAreTooMany() {
    for (int number = 0; number <= ProvenTokens.MOST; number++) {
      tokens.decode(number + " 300");
    }
    proofs.set(0);
    tokens.decode(ProvenTokens.MOST + " 300");
    assertThat(proofs).hasValue(0);
    tokens.decode("0 300");
    assertThat(proofs).hasValue(1);
  }

  private Jwt prove(String token) {
    proofs.incrementAndGet();
    Jwt jwt =
        Jwt.withTokenValue(token)
            .header("alg", "RS256")
            .issuedAt(START)
            .expiresAt(START.plus(Duration.ofSeconds(Long.parseLong(token.split(" ")[1]))))
            .build();
    if (token.startsWith("forged") || stillValid().validate(jwt).hasErrors()) {
      throw new BadJwtException("refused");
    }
    return jwt;
  }

  private OAuth2TokenValidator<Jwt> stillValid() {
    JwtTimestampValidator validator = new JwtTimestampValidator(Duration.ZERO);
    validator.setClock(clock);
    return validator;
  }
}
