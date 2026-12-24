package dev.chargeline.platform.test;

import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantSource;
import java.util.stream.Stream;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

record Endpoint(HttpMethod method, String path, HandlerMethod handler) {

  static Stream<Endpoint> forSignedInPeople(RequestMappingHandlerMapping mappings) {
    return mappings.getHandlerMethods().entrySet().stream()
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
        .filter(endpoint -> endpoint.guard() != null || endpoint.isForEverybody());
  }

  RequiresPermission guard() {
    return handler.getMethodAnnotation(RequiresPermission.class);
  }

  TenantSource.Kind source() {
    TenantSource onMethod = handler.getMethodAnnotation(TenantSource.class);
    return (onMethod != null
            ? onMethod
            : AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), TenantSource.class))
        .value();
  }

  private boolean isForEverybody() {
    return handler.hasMethodAnnotation(SignedInIsEnough.class);
  }

  @Override
  public String toString() {
    return method + " " + path;
  }
}
