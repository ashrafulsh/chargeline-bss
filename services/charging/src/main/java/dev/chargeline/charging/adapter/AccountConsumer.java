package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Notices;
import dev.chargeline.charging.application.Periods;
import dev.chargeline.charging.application.Projections;
import dev.chargeline.charging.application.Projections.AccountChange;
import dev.chargeline.charging.application.Projections.AccountFact;
import dev.chargeline.charging.application.Projections.LineFact;
import dev.chargeline.charging.domain.LineChange;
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
  private final Notices notices;

  AccountConsumer(Projections projections, Periods periods, Notices notices) {
    this.projections = projections;
    this.periods = periods;
    this.notices = notices;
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
    List<AccountChange> accounts =
        projections.accounts(facts(events, "account.", AccountFact.class));
    List<LineChange> lines = projections.lines(facts(events, "subscription.", LineFact.class));
    Stream.concat(
            accounts.stream().map(AccountChange::accountId),
            lines.stream().map(LineChange::accountId))
        .distinct()
        .sorted(Comparator.comparing(UUID::toString))
        .forEach(periods::arrange);
    notices.linesChanged(lines);
    notices.accountsClosed(
        accounts.stream().filter(AccountChange::closed).map(AccountChange::accountId).toList());
  }

  private static <F> List<F> facts(List<Envelope> events, String kind, Class<F> type) {
    return events.stream()
        .filter(event -> event.type().startsWith(kind))
        .map(event -> event.as(type))
        .toList();
  }
}
