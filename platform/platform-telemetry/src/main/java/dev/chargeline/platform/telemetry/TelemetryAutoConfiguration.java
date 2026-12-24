package dev.chargeline.platform.telemetry;

import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.util.Locale;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.http.server.observation.DefaultServerRequestObservationConvention;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationConvention;

@AutoConfiguration(before = OpenTelemetryTracingAutoConfiguration.class)
@Import(TraceInProblems.class)
class TelemetryAutoConfiguration {

  @Bean
  SpanExporters spanExporters(ObjectProvider<SpanExporter> exporters) {
    return SpanExporters.of(exporters.orderedStream().map(SafeSpans::new).toList());
  }

  @Bean
  Sampler sampler(@Value("${management.tracing.sampling.probability:1}") double share) {
    return share >= 1 ? Sampler.alwaysOn() : Sampler.traceIdRatioBased(share);
  }

  @Bean
  FilterRegistrationBean<AccessLog> accessLog() {
    FilterRegistrationBean<AccessLog> filter = new FilterRegistrationBean<>(new AccessLog());
    filter.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
    return filter;
  }

  @Bean
  ServerRequestObservationConvention knownMethodsOnly() {
    return new DefaultServerRequestObservationConvention() {
      @Override
      public String getContextualName(ServerRequestObservationContext call) {
        String route = Objects.requireNonNullElse(call.getPathPattern(), "none");
        return "http " + AccessLog.method(call.getCarrier()).toLowerCase(Locale.ROOT) + " " + route;
      }
    };
  }

  @Bean
  ObservationPredicate noHealthChecks() {
    return (name, context) ->
        !(context instanceof ServerRequestObservationContext call
            && AccessLog.isHealthCheck(call.getCarrier()));
  }

  @Bean
  ObservationPredicate statementsOnlyInsideATrace(ObjectProvider<Tracer> tracer) {
    return (name, context) -> !name.startsWith("jdbc.") || tracer.getObject().currentSpan() != null;
  }
}
