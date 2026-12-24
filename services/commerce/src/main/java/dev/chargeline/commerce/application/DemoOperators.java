package dev.chargeline.commerce.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.time.Duration;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
class DemoOperators {

  private static final Logger LOG = LoggerFactory.getLogger(DemoOperators.class);
  private static final Duration PAUSE = Duration.ofSeconds(2);

  private final TenantDirectory operators;

  DemoOperators(TenantDirectory operators) {
    this.operators = operators;
  }

  void fill(String what, Map<String, Runnable> bySlug) {
    Thread.ofVirtual().name("demo-" + what).start(() -> fillWhenTheyAreThere(what, bySlug));
  }

  private void fillWhenTheyAreThere(String what, Map<String, Runnable> bySlug) {
    Set<Entry<String, Runnable>> waiting = bySlug.entrySet();
    while (!waiting.isEmpty()) {
      waiting =
          waiting.stream()
              .filter(Predicate.not(operator -> filled(what, operator)))
              .collect(Collectors.toSet());
      try {
        Thread.sleep(PAUSE);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  private boolean filled(String what, Entry<String, Runnable> operator) {
    try {
      return operators
          .activeBySlug(operator.getKey())
          .map(
              id ->
                  TenantContext.call(
                      id,
                      () -> {
                        operator.getValue().run();
                        return true;
                      }))
          .orElse(false);
    } catch (RuntimeException failed) {
      LOG.warn("The demo {} of {} are tried again", what, operator.getKey(), failed);
      return false;
    }
  }
}
