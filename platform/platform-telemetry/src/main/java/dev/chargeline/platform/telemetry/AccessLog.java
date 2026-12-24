package dev.chargeline.platform.telemetry;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.util.DisconnectedClientHelper;

final class AccessLog extends OncePerRequestFilter {

  static final String TRACE = "chargeline.trace";
  private static final String HEALTH = "/actuator/health";
  private static final Logger LOG = LoggerFactory.getLogger(AccessLog.class);
  private static final List<HttpMethod> METHODS = List.of(HttpMethod.values());

  static boolean isHealthCheck(HttpServletRequest request) {
    String address = request.getRequestURI();
    return address.equals(HEALTH) || address.startsWith(HEALTH + "/");
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return isHealthCheck(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    request.setAttribute(TRACE, MDC.get("traceId"));
    long start = System.nanoTime();
    int status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
    Exception failure = null;
    try {
      chain.doFilter(request, response);
      status = response.getStatus();
    } catch (ServletException | IOException | RuntimeException thrown) {
      if (response.isCommitted() || !isUnreadable(thrown)) {
        failure = thrown;
        throw thrown;
      }
      status = HttpServletResponse.SC_BAD_REQUEST;
      response.sendError(status);
    } finally {
      String route = route(request);
      line(failure)
          .addKeyValue("route", route)
          .addKeyValue("status", status)
          .addKeyValue("ms", (System.nanoTime() - start) / 1_000_000)
          .log("{} {} {}", method(request), route, status);
    }
  }

  private static LoggingEventBuilder line(Exception failure) {
    return failure == null || DisconnectedClientHelper.isClientDisconnectedException(failure)
        ? LOG.atInfo()
        : LOG.atError().setCause(failure);
  }

  private static boolean isUnreadable(Exception failure) {
    return failure instanceof InvalidParameterException
        || failure.getCause() instanceof InvalidParameterException;
  }

  private static String route(HttpServletRequest request) {
    return ServerHttpObservationFilter.findObservationContext(request)
        .map(ServerRequestObservationContext::getPathPattern)
        .orElse("none");
  }

  static String method(HttpServletRequest request) {
    HttpMethod method = HttpMethod.valueOf(request.getMethod());
    return METHODS.contains(method) ? method.name() : "other";
  }
}
