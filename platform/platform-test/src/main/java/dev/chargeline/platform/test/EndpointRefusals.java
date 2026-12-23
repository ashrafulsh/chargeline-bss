package dev.chargeline.platform.test;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantSource;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
public abstract class EndpointRefusals {

  private static final List<String> ROLES =
      List.of(
          "tenant-admin",
          "catalog-manager",
          "agent",
          "agent-supervisor",
          "order-operator",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor",
          "customer",
          "partner-api",
          "platform-admin",
          "no-such-role");

  @Autowired private RequestMappingHandlerMapping requestMappingHandlerMapping;
  @Autowired private RestTestClient client;

  private record Endpoint(HttpMethod method, String path, HandlerMethod handler) {

    @Override
    public String toString() {
      return method + " " + path;
    }
  }

  @Test
  void nobodyEntersWithoutALogin() {
    assertThat(forSignedInPeople())
        .allSatisfy(
            endpoint -> {
              assertThat(answer(endpoint, null).getStatus()).isEqualTo(401);
              assertThat(answer(endpoint, "rubbish").getStatus()).isEqualTo(401);
            });
  }

  @Test
  void everyRoleWithoutThePermissionIsRefused() {
    assertThat(
            forSignedInPeople()
                .filter(endpoint -> guard(endpoint) != null)
                .filter(endpoint -> source(endpoint) == TenantSource.Kind.TOKEN))
        .allSatisfy(
            endpoint ->
                assertThat(ROLES)
                    .filteredOn(role -> !guard(endpoint).value().isHeldBy(List.of(role)))
                    .isNotEmpty()
                    .allSatisfy(role -> refusedFor(endpoint, role)));
  }

  @Test
  void platformCallsAreClosedToTheStaffOfAnOperator() {
    assertThat(
            forSignedInPeople().filter(endpoint -> source(endpoint) == TenantSource.Kind.PLATFORM))
        .allSatisfy(
            endpoint ->
                assertThat(ROLES)
                    .allSatisfy(
                        role ->
                            assertThat(
                                    answer(
                                            endpoint,
                                            LocalServices.identity().staff(LARKFIELD, role))
                                        .getStatus())
                                .isEqualTo(403)));
  }

  private void refusedFor(Endpoint endpoint, String role) {
    ProblemDetail refusal = answer(endpoint, LocalServices.identity().staff(LARKFIELD, role));
    assertThat(refusal.getStatus()).isEqualTo(403);
    assertThat(refusal.getType()).hasToString("urn:chargeline:problem:access.denied");
    assertThat(refusal.getProperties()).containsEntry("permission", guard(endpoint).value().code());
  }

  private ProblemDetail answer(Endpoint endpoint, String token) {
    return client
        .mutate()
        .defaultHeaders(headers -> headers.remove(HttpHeaders.AUTHORIZATION))
        .build()
        .method(endpoint.method())
        .uri(endpoint.path().replaceAll("\\{[^}]+}", UUID.randomUUID().toString()))
        .headers(
            headers -> {
              headers.setContentType(MediaType.APPLICATION_JSON);
              if (token != null) {
                headers.setBearerAuth(token);
              }
            })
        .exchange()
        .expectBody(ProblemDetail.class)
        .returnResult()
        .getResponseBody();
  }

  private Stream<Endpoint> forSignedInPeople() {
    return requestMappingHandlerMapping.getHandlerMethods().entrySet().stream()
        .filter(
            mapped -> mapped.getValue().getBeanType().getPackageName().startsWith("dev.chargeline"))
        .flatMap(
            mapped ->
                mapped.getKey().getPatternValues().stream()
                    .flatMap(
                        path ->
                            mapped.getKey().getMethodsCondition().getMethods().stream()
                                .map(RequestMethod::asHttpMethod)
                                .map(method -> new Endpoint(method, path, mapped.getValue()))))
        .filter(endpoint -> guard(endpoint) != null || isForEverybody(endpoint));
  }

  private static RequiresPermission guard(Endpoint endpoint) {
    return endpoint.handler().getMethodAnnotation(RequiresPermission.class);
  }

  private static boolean isForEverybody(Endpoint endpoint) {
    return endpoint.handler().hasMethodAnnotation(SignedInIsEnough.class);
  }

  private static TenantSource.Kind source(Endpoint endpoint) {
    TenantSource onMethod = endpoint.handler().getMethodAnnotation(TenantSource.class);
    return (onMethod != null
            ? onMethod
            : AnnotatedElementUtils.findMergedAnnotation(
                endpoint.handler().getBeanType(), TenantSource.class))
        .value();
  }
}
