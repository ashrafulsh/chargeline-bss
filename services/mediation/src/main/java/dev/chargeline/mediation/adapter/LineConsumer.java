package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.application.Identifiers;
import dev.chargeline.mediation.application.Identifiers.LineFact;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class LineConsumer implements EventConsumer {

  private final Identifiers identifiers;

  LineConsumer(Identifiers identifiers) {
    this.identifiers = identifiers;
  }

  @Override
  public String name() {
    return "mediation-lines";
  }

  @Override
  public List<String> topics() {
    return List.of("commerce.account.v1");
  }

  @Override
  public boolean strict() {
    return true;
  }

  @Override
  public void handle(List<Envelope> events) {
    identifiers.learn(
        events.stream()
            .filter(event -> event.type().startsWith("subscription."))
            .map(event -> event.as(LineFact.class))
            .toList());
  }
}
