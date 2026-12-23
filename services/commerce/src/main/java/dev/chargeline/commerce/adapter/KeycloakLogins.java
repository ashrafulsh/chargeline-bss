package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.StaffRole;
import dev.chargeline.commerce.application.StaffLogins;
import dev.chargeline.commerce.domain.StaffMember;
import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@Component
class KeycloakLogins implements StaffLogins {

  private record Account(
      UUID id,
      String username,
      String firstName,
      String lastName,
      boolean enabled,
      long createdTimestamp,
      boolean totp,
      List<String> requiredActions,
      Map<String, List<String>> attributes) {

    boolean isStaffOf(UUID tenant) {
      return attributes != null
          && List.of(tenant.toString()).equals(attributes.get("tenant_id"))
          && !attributes.containsKey("customer_id");
    }

    StaffMember.Login login() {
      return new StaffMember.Login(id, username, firstName, lastName);
    }
  }

  private record Role(String id, String name) {}

  private static final Duration PATIENCE = Duration.ofSeconds(2);
  private static final int MOST_ADMINISTRATORS = 1000;
  private static final Set<String> STAFF_ROLES =
      Arrays.stream(StaffRole.values())
          .map(StaffRole::getValue)
          .collect(Collectors.toUnmodifiableSet());
  private static final Authentication THIS_SERVICE =
      new AnonymousAuthenticationToken(
          "commerce", "commerce", AuthorityUtils.createAuthorityList("commerce"));
  private static final ParameterizedTypeReference<List<Account>> ACCOUNTS =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Role>> ROLES =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<Map<String, Object>> EVERYTHING =
      new ParameterizedTypeReference<>() {};
  private static final String NEEDS_A_CODE = "mfa-required";
  private static final String SET_UP_THE_CODE = "CONFIGURE_TOTP";
  private static final String ONE = "/users/{id}";
  private static final String GIVEN = "/users/{id}/role-mappings/realm";

  private final RestClient keycloak;

  KeycloakLogins(
      RestClient.Builder client,
      @Value("${chargeline.commerce.keycloak}") URI address,
      ClientRegistrationRepository registrations,
      OAuth2AuthorizedClientService tokens) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(PATIENCE).build());
    requests.setReadTimeout(PATIENCE);
    keycloak =
        client
            .requestFactory(requests)
            .baseUrl(address + "/admin/realms/chargeline")
            .requestInterceptor(asThisService(requests, registrations, tokens))
            .configureMessageConverters(
                converters ->
                    converters
                        .registerDefaults()
                        .withJsonConverter(new JacksonJsonHttpMessageConverter()))
            .build();
  }

  @Override
  public Page page(UUID tenant, int first, int size) {
    List<Account> found =
        keycloak
            .get()
            .uri("/users?q=tenant_id:{tenant}&first={first}&max={max}", tenant, first, size + 1)
            .retrieve()
            .body(ACCOUNTS);
    return new Page(
        found.stream()
            .limit(size)
            .filter(account -> account.isStaffOf(tenant))
            .map(account -> new Entry(account.login(), account.enabled()))
            .toList(),
        found.size() > size);
  }

  @Override
  public Optional<StaffMember> find(UUID tenant, UUID id) {
    try {
      Account account = keycloak.get().uri(ONE, id).retrieve().body(Account.class);
      return Optional.of(account)
          .filter(found -> found.isStaffOf(tenant))
          .map(
              found ->
                  new StaffMember(
                      found.login(),
                      found.enabled(),
                      staffRoles(id).stream().map(Role::name).collect(Collectors.toSet())));
    } catch (HttpClientErrorException.NotFound nobody) {
      return Optional.empty();
    }
  }

  @Override
  public boolean hasOpenAdministrator(UUID tenant, UUID besides) {
    return keycloak
        .get()
        .uri(
            "/roles/tenant-admin/users?briefRepresentation=false&first=0&max={max}",
            MOST_ADMINISTRATORS)
        .retrieve()
        .body(ACCOUNTS)
        .stream()
        .anyMatch(
            account ->
                account.enabled() && !account.id().equals(besides) && account.isStaffOf(tenant));
  }

  @Override
  public UUID create(UUID tenant, StaffMember member, String password) {
    StaffMember.Login login = member.login();
    try {
      URI created =
          keycloak
              .post()
              .uri("/users")
              .body(
                  Map.of(
                      "username", login.username(),
                      "firstName", login.firstName(),
                      "lastName", login.lastName(),
                      "enabled", member.enabled(),
                      "attributes", Map.of("tenant_id", List.of(tenant.toString())),
                      "credentials",
                          List.of(
                              Map.of("type", "password", "value", password, "temporary", true))))
              .retrieve()
              .toBodilessEntity()
              .getHeaders()
              .getLocation();
      String path = created.getPath();
      return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    } catch (HttpClientErrorException.Conflict taken) {
      throw new UserRefused(Reason.NAME_TAKEN, "Somebody has this username already.");
    } catch (HttpClientErrorException.BadRequest refused) {
      throw new UserRefused(Reason.INVALID, "The login service does not accept these values.");
    }
  }

  @Override
  public void apply(UUID id, StaffMember.Change change) {
    if (change.roles() != null) {
      giveExactly(id, change.roles());
      askForTheCodeWhereARoleNeedsIt(id);
    }
    Map<String, Object> fields = new HashMap<>();
    fields.put("firstName", change.firstName());
    fields.put("lastName", change.lastName());
    fields.put("enabled", change.enabled());
    fields.values().removeIf(Objects::isNull);
    if (!fields.isEmpty()) {
      write(id, fields);
    }
    if (change.touchesAccess()) {
      keycloak.post().uri("/users/{id}/logout", id).retrieve().toBodilessEntity();
    }
  }

  @Override
  public boolean removeUnfinished(UUID tenant, String username, Instant createdBefore) {
    Optional<Account> unfinished =
        keycloak
            .get()
            .uri("/users?exact=true&username={username}", username)
            .retrieve()
            .body(ACCOUNTS)
            .stream()
            .filter(account -> account.isStaffOf(tenant))
            .filter(account -> account.createdTimestamp() < createdBefore.toEpochMilli())
            .filter(account -> staffRoles(account.id()).isEmpty())
            .findFirst();
    unfinished.ifPresent(account -> delete(account.id()));
    return unfinished.isPresent();
  }

  @Override
  public void delete(UUID id) {
    keycloak.delete().uri(ONE, id).retrieve().toBodilessEntity();
  }

  private void write(UUID id, Map<String, Object> fields) {
    keycloak.put().uri(ONE, id).body(fields).retrieve().toBodilessEntity();
  }

  private void askForTheCodeWhereARoleNeedsIt(UUID id) {
    boolean needed =
        keycloak.get().uri(GIVEN + "/composite", id).retrieve().body(ROLES).stream()
            .anyMatch(role -> NEEDS_A_CODE.equals(role.name()));
    if (!needed) {
      return;
    }
    Account account = keycloak.get().uri(ONE, id).retrieve().body(Account.class);
    if (!account.totp() && !account.requiredActions().contains(SET_UP_THE_CODE)) {
      write(
          id,
          Map.of(
              "requiredActions",
              Stream.concat(account.requiredActions().stream(), Stream.of(SET_UP_THE_CODE))
                  .toList()));
    }
  }

  private void giveExactly(UUID id, Set<String> wanted) {
    List<Role> given = staffRoles(id);
    List<Role> taken = given.stream().filter(role -> !wanted.contains(role.name())).toList();
    if (!taken.isEmpty()) {
      keycloak.method(HttpMethod.DELETE).uri(GIVEN, id).body(taken).retrieve().toBodilessEntity();
    }
    if (given.size() - taken.size() < wanted.size()) {
      List<Role> missing =
          keycloak.get().uri(GIVEN + "/available", id).retrieve().body(ROLES).stream()
              .filter(role -> wanted.contains(role.name()))
              .toList();
      keycloak.post().uri(GIVEN, id).body(missing).retrieve().toBodilessEntity();
    }
  }

  private List<Role> staffRoles(UUID id) {
    return keycloak.get().uri(GIVEN, id).retrieve().body(ROLES).stream()
        .filter(role -> STAFF_ROLES.contains(role.name()))
        .toList();
  }

  private static OAuth2ClientHttpRequestInterceptor asThisService(
      JdkClientHttpRequestFactory requests,
      ClientRegistrationRepository registrations,
      OAuth2AuthorizedClientService tokens) {
    OAuth2ErrorResponseErrorHandler errors = new OAuth2ErrorResponseErrorHandler();
    RestClientClientCredentialsTokenResponseClient login =
        new RestClientClientCredentialsTokenResponseClient();
    login.setRestClient(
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
            .build());
    ClientCredentialsOAuth2AuthorizedClientProvider provider =
        new ClientCredentialsOAuth2AuthorizedClientProvider();
    provider.setAccessTokenResponseClient(login);
    AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
        new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, tokens);
    manager.setAuthorizedClientProvider(provider);
    OAuth2ClientHttpRequestInterceptor interceptor =
        new OAuth2ClientHttpRequestInterceptor(manager);
    interceptor.setClientRegistrationIdResolver(request -> "users");
    interceptor.setPrincipalResolver(request -> THIS_SERVICE);
    interceptor.setAuthorizationFailureHandler(
        OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(tokens));
    return interceptor;
  }
}
