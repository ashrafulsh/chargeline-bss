package dev.chargeline.gateway.adapter;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import java.net.MalformedURLException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.AbstractRestClientOAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@EnableConfigurationProperties(GatewaySettings.class)
class Keycloak {

  private static final Logger LOG = LoggerFactory.getLogger(Keycloak.class);
  private static final String CLIENT = "chargeline-gateway";
  private static final String LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";
  private static final Duration PATIENCE = Duration.ofSeconds(5);
  private static final int KEY_BYTES = 64 * 1024;

  private final ClientRegistration client;
  private final RestClient http;
  private final RestClientRefreshTokenTokenResponseClient refresh =
      new RestClientRefreshTokenTokenResponseClient();
  private final RestClientAuthorizationCodeTokenResponseClient codes =
      new RestClientAuthorizationCodeTokenResponseClient();
  private final JwtDecoder idTokens;
  private final JwtDecoder logoutTokens;

  Keycloak(GatewaySettings settings) throws MalformedURLException {
    String inside = settings.realmInside() + "/protocol/openid-connect";
    client =
        ClientRegistration.withRegistrationId("keycloak")
            .clientId(CLIENT)
            .clientSecret(settings.clientSecret())
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .scope("openid", "profile")
            .redirectUri(settings.address() + BrowserSecurity.CALLBACK)
            .authorizationUri(settings.issuer() + "/protocol/openid-connect/auth")
            .tokenUri(inside + "/token")
            .jwkSetUri(inside + "/certs")
            .issuerUri(settings.issuer().toString())
            .build();
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            java.net.http.HttpClient.newBuilder().connectTimeout(PATIENCE).build());
    requests.setReadTimeout(PATIENCE);
    http = RestClient.builder().requestFactory(requests).baseUrl(settings.realmInside()).build();
    OAuth2ErrorResponseErrorHandler errors = new OAuth2ErrorResponseErrorHandler();
    RestClient tokens =
        RestClient.builder()
            .requestFactory(requests)
            .configureMessageConverters(
                converters ->
                    converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .defaultStatusHandler(
                HttpStatusCode::isError,
                (request, response) ->
                    errors.handleError(request.getURI(), request.getMethod(), response))
            .build();
    refresh.setRestClient(tokens);
    codes.setRestClient(tokens);
    int timeout = Math.toIntExact(PATIENCE.toMillis());
    JWKSource<SecurityContext> keys =
        JWKSourceBuilder.<SecurityContext>create(
                URI.create(inside + "/certs").toURL(),
                new DefaultResourceRetriever(timeout, timeout, KEY_BYTES))
            .build();
    idTokens =
        decoder(keys, List.of(new JwtTimestampValidator(), new OidcIdTokenValidator(client)));
    logoutTokens =
        decoder(
            keys,
            List.of(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(settings.issuer().toString()),
                new JwtClaimValidator<List<String>>(
                    "aud", audience -> audience != null && audience.contains(CLIENT)),
                new JwtClaimValidator<Map<String, Object>>(
                    "events", events -> events != null && events.containsKey(LOGOUT_EVENT)),
                Keycloak::hasNoNonce,
                new JwtClaimValidator<>("sid", String.class::isInstance)));
  }

  ClientRegistration client() {
    return client;
  }

  AbstractRestClientOAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> codes() {
    return codes;
  }

  JwtDecoder idTokens() {
    return idTokens;
  }

  Jwt logoutToken(String token) {
    return logoutTokens.decode(token);
  }

  boolean answers() {
    try {
      http.get().uri("/.well-known/openid-configuration").retrieve().toBodilessEntity();
      return true;
    } catch (RestClientException away) {
      LOG.warn("Keycloak does not answer: {}", away.getMessage());
      return false;
    }
  }

  OAuth2AccessTokenResponse renew(OAuth2AccessToken access, OAuth2RefreshToken refreshToken) {
    return refresh.getTokenResponse(
        new OAuth2RefreshTokenGrantRequest(client, access, refreshToken));
  }

  void end(OAuth2RefreshToken login) {
    try {
      http.post()
          .uri("/protocol/openid-connect/logout")
          .contentType(MediaType.APPLICATION_FORM_URLENCODED)
          .body(
              MultiValueMap.fromSingleValue(
                  Map.of(
                      "client_id", client.getClientId(),
                      "client_secret", client.getClientSecret(),
                      "refresh_token", login.getTokenValue())))
          .retrieve()
          .toBodilessEntity();
    } catch (RestClientException away) {
      LOG.warn("Keycloak did not end the login: {}", away.getMessage());
    }
  }

  private static OAuth2TokenValidatorResult hasNoNonce(Jwt token) {
    return token.hasClaim("nonce")
        ? OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))
        : OAuth2TokenValidatorResult.success();
  }

  private static JwtDecoder decoder(
      JWKSource<SecurityContext> keys, List<OAuth2TokenValidator<Jwt>> rules) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(keys).build();
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(rules));
    return decoder;
  }
}
