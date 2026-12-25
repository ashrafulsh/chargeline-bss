package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Periods;
import dev.chargeline.charging.application.Projections;
import dev.chargeline.charging.application.Projections.AccountFact;
import dev.chargeline.charging.application.Projections.LineFact;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class AccountConsumer implements EventConsumer {

  private final Projections projections;
  private final Periods periods;

  AccountConsumer(Projections projections, Periods periods) {
    this.projections = projections;
    this.periods = periods;
  }

  @Override
  public String name() {
    return "charging-accounts";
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
    Stream.concat(
            projections.accounts(facts(events, "account.", AccountFact.class)).stream(),
            projections.lines(facts(events, "subscription.", LineFact.class)).stream())
        .distinct()
        .sorted(Comparator.comparing(UUID::toString))
        .forEach(periods::arrange);
  }

  private static <F> List<F> facts(List<Envelope> events, String kind, Class<F> type) {
    return events.stream()
        .filter(event -> event.type().startsWith(kind))
        .map(event -> event.as(type))
        .toList();
  }
}
