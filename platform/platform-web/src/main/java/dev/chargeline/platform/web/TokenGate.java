package dev.chargeline.platform.web;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

public final class TokenGate {

  private static final Logger LOG = LoggerFactory.getLogger(TokenGate.class);
  private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(1);
  private static final Duration KEYS_ARE_FRESH = Duration.ofMinutes(10);
  private static final Duration KEYS_OUTLIVE_AN_OUTAGE = Duration.ofHours(1);
  private static final Duration KEY_REQUEST = Duration.ofSeconds(2);
  private static final int KEY_BYTES = 64 * 1024;

  private final String issuer;
  private final JsonMapper json;
  private final JWKSource<SecurityContext> keys;

  TokenGate(PlatformWebSettings settings, JsonMapper json) {
    this.issuer = settings.identity().issuer();
    this.json = json;
    int timeout = Math.toIntExact(KEY_REQUEST.toMillis());
    this.keys =
        JWKSourceBuilder.<SecurityContext>create(
                settings.identity().keys(),
                new DefaultResourceRetriever(timeout, timeout, KEY_BYTES))
            .cache(KEYS_ARE_FRESH.toMillis(), Duration.ofSeconds(15).toMillis())
            .outageTolerant(KEYS_OUTLIVE_AN_OUTAGE.toMillis())
            .build();
  }

  public JwtDecoder decoderFor(String audience) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(keys).build();
    OAuth2TokenValidator<Jwt> claims =
        new DelegatingOAuth2TokenValidator<>(
            List.of(
                new JwtTimestampValidator(CLOCK_DIFFERENCE),
                new JwtIssuerValidator(issuer),
                new JwtAudienceValidator(audience)));
    decoder.setJwtValidator(claims);
    return new ProvenTokens(decoder, claims, Clock.systemUTC());
  }

  public HttpSecurity closeBehind(HttpSecurity http, JwtDecoder decoder) {
    AuthenticationEntryPoint signInFirst =
        (request, response, refused) -> {
          response.setHeader("WWW-Authenticate", "Bearer");
          write(response, Problems.of(HttpStatus.UNAUTHORIZED, "login.required", "Sign in first."));
        };
    AuthenticationEntryPoint keysAway =
        (request, response, outage) -> {
          LOG.warn("the signing keys cannot be loaded: {}", outage.getMessage());
          write(
              response,
              Problems.of(
                  HttpStatus.SERVICE_UNAVAILABLE,
                  "login.unavailable",
                  "The login service does not answer. Try again in a moment."));
        };
    AccessDeniedHandler denied =
        (request, response, refused) ->
            write(
                response,
                Problems.of(HttpStatus.FORBIDDEN, "access.denied", "This is not open to you."));
    return http.oauth2ResourceServer(
            tokens ->
                tokens
                    .jwt(jwt -> jwt.decoder(decoder))
                    .authenticationEntryPoint(signInFirst)
                    .accessDeniedHandler(denied)
                    .withObjectPostProcessor(
                        new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                          @Override
                          public <F extends BearerTokenAuthenticationFilter> F postProcess(
                              F filter) {
                            filter.setAuthenticationFailureHandler(
                                (request, response, refused) -> {
                                  if (refused instanceof AuthenticationServiceException) {
                                    keysAway.commence(request, response, refused);
                                  } else {
                                    signInFirst.commence(request, response, refused);
                                  }
                                });
                            return filter;
                          }
                        }))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable);
  }

  private void write(HttpServletResponse response, ProblemDetail problem) throws IOException {
    problem.setProperty("traceId", MDC.get("traceId"));
    response.setStatus(problem.getStatus());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    json.writeValue(response.getOutputStream(), problem);
  }
}
