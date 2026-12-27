package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.commerce.application.Notifications.Wish;
import dev.chargeline.commerce.domain.MessageValues;
import dev.chargeline.commerce.domain.UsageGroup;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty("chargeline.notifications.enabled")
@TenantSource(Kind.MESSAGE)
class BalanceConsumer implements EventConsumer {

  private record Share(
      UUID accountId,
      UsageGroup.Unit unit,
      BigDecimal ratio,
      BigDecimal granted,
      Instant validTo) {}

  private record Cap(
      UUID accountId,
      String code,
      String kind,
      BigDecimal limit,
      BigDecimal used,
      String currency,
      Instant validTo) {}

  private record Credit(UUID accountId, BigDecimal limit, String currency) {}

  private record Renewal(
      UUID accountId, String offer, BigDecimal price, String currency, BigDecimal available) {}

  private final Notifications notifications;

  BalanceConsumer(Notifications notifications) {
    this.notifications = notifications;
  }

  @Override
  public String name() {
    return "commerce-notifications";
  }

  @Override
  public List<String> topics() {
    return List.of("charging.balance.v1");
  }

  @Override
  public void handle(List<Envelope> events) {
    notifications.plan(events.stream().flatMap(BalanceConsumer::wish).toList());
  }

  private static Stream<Wish> wish(Envelope event) {
    return switch (event.type()) {
      case "balance.threshold-crossed" -> Stream.of(share(event, event.as(Share.class)));
      case "cap.threshold-crossed" -> cap(event, event.as(Cap.class));
      case "balance.exhausted" -> {
        Credit credit = event.as(Credit.class);
        yield Stream.of(
            wish(
                event,
                credit.accountId(),
                "balance-exhausted",
                zone -> filled("limit", MessageValues.money(credit.limit(), credit.currency()))));
      }
      case "period.renewal-failed" -> {
        Renewal renewal = event.as(Renewal.class);
        yield Stream.of(
            wish(
                event,
                renewal.accountId(),
                "renewal-failed",
                zone ->
                    filled(
                        "offer", renewal.offer(),
                        "price", MessageValues.money(renewal.price(), renewal.currency()),
                        "available",
                            MessageValues.money(renewal.available(), renewal.currency()))));
      }
      default -> Stream.empty();
    };
  }

  private static Wish share(Envelope event, Share share) {
    return wish(
        event,
        share.accountId(),
        share.ratio().compareTo(BigDecimal.ONE) >= 0 ? "allowance-100" : "allowance-80",
        zone ->
            filled(
                "allowance", MessageValues.amount(share.unit(), share.granted()),
                "until", MessageValues.day(share.validTo(), zone)));
  }

  private static Stream<Wish> cap(Envelope event, Cap cap) {
    String type =
        switch (cap.kind()) {
          case "WARNING" -> "cap-80";
          case "REACHED" -> "cap-100";
          case "EXTRA" -> "cap-extra";
          default -> null;
        };
    return type == null
        ? Stream.empty()
        : Stream.of(
            wish(
                event,
                cap.accountId(),
                type,
                zone ->
                    filled(
                        "cap", cap.code().toLowerCase(Locale.ROOT).replace('_', ' '),
                        "used", MessageValues.money(cap.used(), cap.currency()),
                        "limit", MessageValues.money(cap.limit(), cap.currency()),
                        "until", MessageValues.day(cap.validTo(), zone))));
  }

  private static Map<String, String> filled(String... namesAndValues) {
    Map<String, String> filled = new HashMap<>();
    for (int place = 0; place < namesAndValues.length; place += 2) {
      if (namesAndValues[place + 1] != null) {
        filled.put(namesAndValues[place], namesAndValues[place + 1]);
      }
    }
    return filled;
  }

  private static Wish wish(
      Envelope event, UUID account, String type, Function<ZoneId, Map<String, String>> values) {
    return new Wish(event.id(), account, type, event.occurredAt(), values);
  }
}
