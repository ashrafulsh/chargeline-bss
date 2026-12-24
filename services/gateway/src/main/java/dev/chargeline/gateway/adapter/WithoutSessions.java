package dev.chargeline.gateway.adapter;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
class WithoutSessions extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(WithoutSessions.class);

  private static final Set<String> LOGIN = Set.of(LoginStart.PATH, BrowserSecurity.CALLBACK);

  private final HandlerExceptionResolver problems;
  private final MeterRegistry metrics;

  WithoutSessions(
      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver problems,
      MeterRegistry metrics) {
    this.problems = problems;
    this.metrics = metrics;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    try {
      chain.doFilter(request, response);
    } catch (DataAccessException outage) {
      if (response.isCommitted()) {
        throw outage;
      }
      LOG.warn("the session store does not answer: {}", outage.getMessage());
      response.resetBuffer();
      if (LOGIN.contains(request.getRequestURI())) {
        metrics.counter("cl.login", "result", "sessions").increment();
        response.sendRedirect("/login?reason=sessions");
      } else {
        problems.resolveException(
            request,
            response,
            null,
            Problems.refusal(
                HttpStatus.SERVICE_UNAVAILABLE,
                "sessions.unavailable",
                "The sign-in sessions cannot be read. Try again in a moment."));
      }
    }
  }
}
