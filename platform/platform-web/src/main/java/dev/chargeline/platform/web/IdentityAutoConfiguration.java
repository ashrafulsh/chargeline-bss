package dev.chargeline.platform.web;

import static org.springframework.security.config.Customizer.withDefaults;

import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import jakarta.servlet.DispatcherType;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
    beforeName = {
      "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
      "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"
    })
@EnableConfigurationProperties(PlatformWebSettings.class)
class IdentityAutoConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(IdentityAutoConfiguration.class);
  private static final String AUDIENCE = "chargeline-api";
  private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(1);
  private static final Duration KEYS_ARE_FRESH = Duration.ofMinutes(10);
  private static final Duration KEYS_OUTLIVE_AN_OUTAGE = Duration.ofHours(1);
  private static final Duration KEY_REQUEST = Duration.ofSeconds(2);
  private static final int KEY_BYTES = 64 * 1024;

  @Bean
  JwtDecoder jwtDecoder(PlatformWebSettings settings) {
    int timeout = Math.toIntExact(KEY_REQUEST.toMillis());
    var keys =
        JWKSourceBuilder.<SecurityContext>create(
                settings.identity().keys(),
                new DefaultResourceRetriever(timeout, timeout, KEY_BYTES))
            .cache(KEYS_ARE_FRESH.toMillis(), Duration.ofSeconds(15).toMillis())
            .outageTolerant(KEYS_OUTLIVE_AN_OUTAGE.toMillis())
            .build();
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(keys).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            List.of(
                new JwtTimestampValidator(CLOCK_DIFFERENCE),
                new JwtIssuerValidator(settings.identity().issuer()),
                new JwtAudienceValidator(AUDIENCE))));
    return decoder;
  }

  @Bean
  HttpFirewall firewall() {
    StrictHttpFirewall firewall = new StrictHttpFirewall();
    firewall.setAllowedHttpMethods(
        List.of("DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT", "QUERY"));
    return firewall;
  }

  @Bean
  SecurityFilterChain protectedByToken(
      HttpSecurity http, PlatformWebSettings settings, JsonMapper json) {
    AuthenticationEntryPoint signInFirst =
        (request, response, refused) -> {
          response.setHeader("WWW-Authenticate", "Bearer");
          write(
              response,
              json,
              Problems.of(HttpStatus.UNAUTHORIZED, "login.required", "Sign in first."));
        };
    AuthenticationEntryPoint keysAway =
        (request, response, outage) -> {
          LOG.warn("the signing keys cannot be loaded: {}", outage.getMessage());
          write(
              response,
              json,
              Problems.of(
                  HttpStatus.SERVICE_UNAVAILABLE,
                  "login.unavailable",
                  "The login service does not answer. Try again in a moment."));
        };
    AccessDeniedHandler denied =
        (request, response, refused) ->
            write(
                response,
                json,
                Problems.of(HttpStatus.FORBIDDEN, "access.denied", "This is not open to you."));
    return http.authorizeHttpRequests(
            paths ->
                paths
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers("/actuator/health/**")
                    .permitAll()
                    .requestMatchers(settings.openPaths().toArray(String[]::new))
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(
            tokens ->
                tokens
                    .jwt(withDefaults())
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
        .requestCache(AbstractHttpConfigurer::disable)
        .build();
  }

  private static void write(
      jakarta.servlet.http.HttpServletResponse response, JsonMapper json, ProblemDetail problem)
      throws java.io.IOException {
    problem.setProperty("traceId", MDC.get("traceId"));
    response.setStatus(problem.getStatus());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    json.writeValue(response.getOutputStream(), problem);
  }
}
