package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.TopUps;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class PaymentConsumer implements EventConsumer {

  private final TopUps topUps;

  PaymentConsumer(TopUps topUps) {
    this.topUps = topUps;
  }

  @Override
  public String name() {
    return "charging-payments";
  }

  @Override
  public List<String> topics() {
    return List.of("billing.receivable.v1");
  }

  @Override
  public void handle(List<Envelope> events) {
    events.stream()
        .filter(event -> event.type().equals("payment.captured"))
        .map(event -> event.as(TopUps.Captured.class))
        .sorted(Comparator.comparing(payment -> String.valueOf(payment.accountId())))
        .forEach(topUps::credit);
  }
}
