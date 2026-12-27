package dev.chargeline.charging.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class Rounds {

  private static final Logger LOG = LoggerFactory.getLogger(Rounds.class);
  private static final UUID BEFORE_ALL = new UUID(0, 0);

  private final TenantDirectory operators;

  Rounds(TenantDirectory operators) {
    this.operators = operators;
  }

  <P> void work(String what, UnaryOperator<P> page) {
    Map<UUID, P> places = new HashMap<>();
    boolean isMore = true;
    while (isMore) {
      isMore = false;
      for (Optional<UUID> operator = operators.after(BEFORE_ALL);
          operator.isPresent();
          operator = operators.after(operator.get())) {
        UUID one = operator.get();
        try {
          P last = TenantContext.call(one, () -> page.apply(places.get(one)));
          if (last != null) {
            places.put(one, last);
            isMore = true;
          }
        } catch (RuntimeException failed) {
          LOG.error("The {} of operator {} wait for the next round", what, one, failed);
        }
      }
    }
  }
}
