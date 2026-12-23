package dev.chargeline.platform.web;

import dev.chargeline.platform.core.SignedLinks;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.TenantSource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

final class TenantScopedHandlerAdapter extends RequestMappingHandlerAdapter {

  private static final String OUR_CODE = "dev.chargeline.";
  private static final String PLATFORM_ROLE = "platform-admin";

  private final TenantDirectory tenants;
  private final ObjectProvider<SignedLinks> links;
  private final Clock clock;

  TenantScopedHandlerAdapter(
      TenantDirectory tenants, ObjectProvider<SignedLinks> links, Clock clock) {
    this.tenants = tenants;
    this.links = links;
    this.clock = clock;
  }

  @Override
  protected ModelAndView handleInternal(
      HttpServletRequest request, HttpServletResponse response, HandlerMethod handler)
      throws Exception {
    if (!handler.getBeanType().getName().startsWith(OUR_CODE)) {
      return super.handleInternal(request, response, handler);
    }
    TenantSource source = sourceOf(handler);
    return switch (source.value()) {
      case NONE -> super.handleInternal(request, response, handler);
      case PLATFORM -> {
        requirePlatformAdmin();
        yield super.handleInternal(request, response, handler);
      }
      default -> {
        UUID tenant = tenantOf(source, request);
        yield TenantContext.<ModelAndView, Exception>call(
            tenant, () -> super.handleInternal(request, response, handler));
      }
    };
  }

  private static TenantSource sourceOf(HandlerMethod handler) {
    TenantSource source = handler.getMethodAnnotation(TenantSource.class);
    if (source == null) {
      source =
          AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), TenantSource.class);
    }
    if (source == null) {
      throw new IllegalStateException(handler + " does not say where its tenant comes from");
    }
    return source;
  }

  private UUID tenantOf(TenantSource source, HttpServletRequest request) {
    return switch (source.value()) {
      case TOKEN -> ofToken();
      case SERVICE_PATH -> ofServicePath(source.role(), request);
      case SIGNED_LINK -> ofSignedLink(source.link(), request);
      case SLUG ->
          tenants.activeBySlug(pathPart(request, "slug")).orElseThrow(this::noSuchOperator);
      default ->
          throw new IllegalStateException(source.value() + " is not a tenant source of a request");
    };
  }

  private UUID ofToken() {
    String tenant = token().getClaimAsString("tenant_id");
    if (tenant == null) {
      throw forbidden("tenant.missing", "This login does not belong to an operator.");
    }
    return active(tenant);
  }

  private UUID ofServicePath(String role, HttpServletRequest request) {
    Jwt token = token();
    if (role.isEmpty() || token.hasClaim("tenant_id") || !roles(token).contains(role)) {
      throw forbidden("service.not-allowed", "This call is not open to the caller.");
    }
    return active(pathPart(request, "tenantId"));
  }

  private UUID ofSignedLink(String kind, HttpServletRequest request) {
    SignedLinks.Target target =
        links
            .getObject()
            .read(kind, pathPart(request, "token"), clock.instant())
            .orElseThrow(
                () ->
                    Problems.refusal(
                        HttpStatus.UNAUTHORIZED,
                        "link.invalid",
                        "This link is not valid or has expired."));
    request.setAttribute(SignedLinks.Target.class.getName(), target);
    return active(target.tenant());
  }

  private void requirePlatformAdmin() {
    Jwt token = token();
    if (token.hasClaim("tenant_id") || !roles(token).contains(PLATFORM_ROLE)) {
      throw forbidden("platform.not-allowed", "This call is open to platform administrators only.");
    }
  }

  private UUID active(String tenant) {
    try {
      return active(UUID.fromString(tenant));
    } catch (IllegalArgumentException notAnId) {
      throw notActive();
    }
  }

  private UUID active(UUID tenant) {
    if (!tenants.isActive(tenant)) {
      throw notActive();
    }
    return tenant;
  }

  private static ErrorResponseException notActive() {
    return forbidden("tenant.not-active", "This operator is not active.");
  }

  private static Jwt token() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken signedIn) {
      return signedIn.getToken();
    }
    throw Problems.refusal(HttpStatus.UNAUTHORIZED, "login.required", "Sign in first.");
  }

  private static List<String> roles(Jwt token) {
    List<String> roles = token.getClaimAsStringList("roles");
    return roles == null ? List.of() : roles;
  }

  private static String pathPart(HttpServletRequest request, String name) {
    Object parts = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
    if (parts instanceof Map<?, ?> all && all.get(name) instanceof String part) {
      return part;
    }
    throw new IllegalStateException("the path has no part named " + name);
  }

  private ErrorResponseException noSuchOperator() {
    return Problems.refusal(
        HttpStatus.NOT_FOUND, "tenant.unknown", "There is no operator with this name.");
  }

  private static ErrorResponseException forbidden(String code, String detail) {
    return Problems.refusal(HttpStatus.FORBIDDEN, code, detail);
  }
}
