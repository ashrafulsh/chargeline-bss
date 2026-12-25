package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Plans;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class OfferConsumer implements EventConsumer {

  private final Plans plans;

  OfferConsumer(Plans plans) {
    this.plans = plans;
  }

  @Override
  public String name() {
    return "charging-offers";
  }

  @Override
  public List<String> topics() {
    return List.of("commerce.catalog.v1");
  }

  @Override
  public boolean strict() {
    return true;
  }

  @Override
  public void handle(List<Envelope> events) {
    plans.keep(
        events.stream()
            .filter(event -> event.type().startsWith("offering."))
            .map(event -> event.as(Plans.Offer.class))
            .toList());
  }
}
