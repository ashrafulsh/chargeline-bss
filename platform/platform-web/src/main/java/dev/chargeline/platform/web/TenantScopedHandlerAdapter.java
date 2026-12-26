package dev.chargeline.platform.web;

import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.SignedLinks;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.TenantSource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

final class TenantScopedHandlerAdapter extends RequestMappingHandlerAdapter {

  private static final String OUR_CODE = "dev.chargeline.";

  private final TenantDirectory tenants;
  private final ObjectProvider<SignedLinks> links;
  private final ObjectProvider<NetworkCallers> network;
  private final Clock clock;
  private final Permissions permissions;
  private final IdempotentCalls calls;

  TenantScopedHandlerAdapter(
      TenantDirectory tenants,
      ObjectProvider<SignedLinks> links,
      ObjectProvider<NetworkCallers> network,
      Clock clock,
      Permissions permissions,
      IdempotentCalls calls) {
    this.tenants = tenants;
    this.links = links;
    this.network = network;
    this.clock = clock;
    this.permissions = permissions;
    this.calls = calls;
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
      case NONE -> withoutTenant(request, response, handler);
      case PLATFORM -> {
        requirePlatformAdmin();
        requirePermission(handler);
        yield withoutTenant(request, response, handler);
      }
      default -> {
        UUID tenant = tenantOf(source, request);
        if (source.value() == TenantSource.Kind.TOKEN) {
          requirePermission(handler);
        }
        yield TenantContext.<ModelAndView, Exception>call(
            tenant, () -> inTenant(request, response, handler));
      }
    };
  }

  private ModelAndView withoutTenant(
      HttpServletRequest request, HttpServletResponse response, HandlerMethod handler)
      throws Exception {
    if (handler.hasMethodAnnotation(Idempotent.class)) {
      throw new IllegalStateException(handler + " has no operator to keep its answers for");
    }
    StrictParameters.require(handler, request);
    return super.handleInternal(request, response, handler);
  }

  private ModelAndView inTenant(
      HttpServletRequest request, HttpServletResponse response, HandlerMethod handler)
      throws Exception {
    StrictParameters.require(handler, request);
    return handler.hasMethodAnnotation(Idempotent.class)
        ? calls.handle(
            request, response, (again, answer) -> super.handleInternal(again, answer, handler))
        : super.handleInternal(request, response, handler);
  }

  private void requirePermission(HandlerMethod handler) {
    RequiresPermission required = handler.getMethodAnnotation(RequiresPermission.class);
    if (required != null) {
      permissions.require(required.value(), required.partToo());
    } else if (!handler.hasMethodAnnotation(SignedInIsEnough.class)) {
      throw new IllegalStateException(handler + " does not say who may call it");
    }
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
      case NF -> network.getObject().operatorOf(request, Permissions.token());
      case SERVICE_PATH -> ofServicePath(source.role(), request);
      case SIGNED_LINK -> ofSignedLink(source.link(), request);
      case SLUG ->
          tenants.activeBySlug(pathPart(request, "slug")).orElseThrow(this::noSuchOperator);
      default ->
          throw new IllegalStateException(source.value() + " is not a tenant source of a request");
    };
  }

  private UUID ofToken() {
    String tenant = Permissions.token().getClaimAsString("tenant_id");
    if (tenant == null) {
      throw forbidden("tenant.missing", "This login does not belong to an operator.");
    }
    return active(tenant);
  }

  private UUID ofServicePath(String[] open, HttpServletRequest request) {
    Jwt token = Permissions.token();
    List<String> held = token.hasClaim("tenant_id") ? List.of() : Permissions.rolesOf(token);
    Caller.actsAs(
        Arrays.stream(open)
            .filter(held::contains)
            .findFirst()
            .orElseThrow(
                () -> forbidden("service.not-allowed", "This call is not open to the caller.")));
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
    Jwt token = Permissions.token();
    if (token.hasClaim("tenant_id") || !Permissions.rolesOf(token).contains(Caller.PLATFORM_ROLE)) {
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
