package dev.chargeline.gateway.adapter;

import static org.springframework.security.config.Customizer.withDefaults;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.AbstractFilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.session.SessionRepository;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
class BrowserSecurity {

  static final String CALLBACK = "/auth/callback";
  static final Set<String> OPEN = Set.of(LoginStart.PATH, CALLBACK, BackChannel.PATH);
  static final String CSRF_HEADER = "X-XSRF-TOKEN";

  private static final String SIGNED_IN =
      HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
  private static final String SAFE_PAGE =
      "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:;"
          + " frame-ancestors 'none'; base-uri 'none'";

  @Bean
  static BeanPostProcessor sessionsOnlyWhereNeededAndReadable() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessBeforeInitialization(Object bean, String name) {
        if (name.equals("sessionRepositoryFilterRegistration")) {
          ((AbstractFilterRegistrationBean<?>) bean).addUrlPatterns("/api/*", "/auth/*");
        }
        return bean;
      }

      @Override
      public Object postProcessAfterInitialization(Object bean, String name) {
        return bean instanceof SessionRepository<?> stored ? new ReadableSessions<>(stored) : bean;
      }
    };
  }

  @Bean
  HttpFirewall firewall(GatewaySettings settings) {
    StrictHttpFirewall firewall = new StrictHttpFirewall();
    firewall.setAllowedHostnames(settings.hosts()::contains);
    return firewall;
  }

  @Bean
  ClientRegistrationRepository clients(Keycloak keycloak) {
    return new InMemoryClientRegistrationRepository(keycloak.client());
  }

  @Bean
  JwtDecoderFactory<ClientRegistration> idTokens(Keycloak keycloak) {
    return client -> keycloak.idTokens();
  }

  @Bean
  @Order(1)
  SecurityFilterChain signedInPart(
      HttpSecurity http,
      Keycloak keycloak,
      AccessTokens tokens,
      LoginSessions sessions,
      MeterRegistry metrics,
      StringRedisTemplate redis,
      GatewaySettings settings,
      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver problems) {
    CookieCsrfTokenRepository csrf = CookieCsrfTokenRepository.withHttpOnlyFalse();
    csrf.setCookieName("__Host-cl-csrf");
    csrf.setHeaderName(CSRF_HEADER);
    csrf.setCookieCustomizer(cookie -> cookie.path("/").secure(true).sameSite("Lax"));
    return http.securityMatcher("/api/**", "/auth/**")
        .authorizeHttpRequests(
            paths ->
                paths
                    .requestMatchers(OPEN.toArray(String[]::new))
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2Login(
            login ->
                login
                    .loginPage("/login")
                    .loginProcessingUrl(CALLBACK)
                    .authorizedClientRepository(tokens.store())
                    .authorizationEndpoint(
                        start -> start.authorizationRequestResolver(new LoginStart(keycloak)))
                    .tokenEndpoint(codes -> codes.accessTokenResponseClient(keycloak.codes()))
                    .successHandler(
                        (request, response, person) -> {
                          HttpSession session = request.getSession();
                          sessions.remember((OAuth2AuthenticationToken) person, session.getId());
                          Object page = session.getAttribute(LoginStart.RETURN_PATH);
                          session.removeAttribute(LoginStart.RETURN_PATH);
                          session.removeAttribute(Operators.OPERATOR);
                          response.addHeader(
                              HttpHeaders.SET_COOKIE, LoginStart.askForPassword(Duration.ZERO));
                          metrics.counter("cl.login", "result", "success").increment();
                          response.sendRedirect(
                              Objects.requireNonNullElse(page, ReturnPath.START).toString());
                        })
                    .failureHandler(
                        (request, response, refused) -> {
                          HttpSession session = request.getSession(false);
                          if (session != null && session.getAttribute(SIGNED_IN) != null) {
                            response.sendRedirect(ReturnPath.START);
                            return;
                          }
                          metrics.counter("cl.login", "result", "failed").increment();
                          Object page =
                              session == null ? null : session.getAttribute(LoginStart.RETURN_PATH);
                          response.sendRedirect(LoginStart.pageWithReason("failed", (String) page));
                        }))
        .logout(
            logout ->
                logout
                    .logoutUrl("/auth/logout")
                    .addLogoutHandler(
                        (request, response, person) -> {
                          if (person != null) {
                            keycloak.end(tokens.held(request, person).getRefreshToken());
                            response.addHeader(
                                HttpHeaders.SET_COOKIE,
                                LoginStart.askForPassword(LoginSessions.LONGEST_LOGIN));
                          }
                        })
                    .logoutSuccessHandler(
                        (request, response, person) ->
                            response.sendRedirect(
                                "/login?reason=signed-out", HttpServletResponse.SC_SEE_OTHER)))
        .csrf(
            foreign ->
                foreign.spa().csrfTokenRepository(csrf).ignoringRequestMatchers(BackChannel.PATH))
        .exceptionHandling(
            refusals ->
                refusals
                    .authenticationEntryPoint(
                        (request, response, refused) ->
                            problems.resolveException(
                                request, response, null, Problems.loginRequired()))
                    .accessDeniedHandler(
                        (request, response, refused) ->
                            problems.resolveException(
                                request,
                                response,
                                null,
                                Problems.refusal(
                                    HttpStatus.FORBIDDEN,
                                    "request.foreign",
                                    "This request did not come from an open Chargeline page."
                                        + " Load the page again."))))
        .requestCache(AbstractHttpConfigurer::disable)
        .headers(BrowserSecurity::safe)
        .addFilterAfter(
            new Limits(redis, problems, metrics, settings.loginsPerMinute()),
            HeaderWriterFilter.class)
        .addFilterAfter(new TokenRelay(tokens, problems), AuthorizationFilter.class)
        .build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain openPart(HttpSecurity http) {
    return http.authorizeHttpRequests(paths -> paths.anyRequest().permitAll())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .headers(BrowserSecurity::safe)
        .build();
  }

  private static void safe(HeadersConfigurer<HttpSecurity> headers) {
    headers
        .contentSecurityPolicy(policy -> policy.policyDirectives(SAFE_PAGE))
        .referrerPolicy(policy -> policy.policy(ReferrerPolicy.SAME_ORIGIN))
        .contentTypeOptions(withDefaults());
  }
}
