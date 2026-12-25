package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.EXTRA_LINE;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.START;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OrderItem.Start;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class Orders {

  static final Offer FIBRE = kind("LK-BB-250", OfferKind.BROADBAND);
  static final Offer POCKET = kind("LK-PRE-10", OfferKind.PREPAID);
  static final Offer OLD_POCKET = kind("LK-PRE-5", OfferKind.PREPAID);
  static final Offer EXTRA_DATA =
      new Offer(
          UUID.nameUUIDFromBytes("LK-ADD-5G".getBytes()),
          "LK-ADD-5G",
          OfferKind.ADDON,
          "Extra 5 GiB",
          List.of("LK-POST-20", "LK-POST-35", "LK-PRE-10"));

  private Orders() {}

  private static Offer kind(String code, OfferKind kind) {
    return new Offer(UUID.nameUUIDFromBytes(code.getBytes()), code, kind, code, List.of());
  }

  static Parts parts() {
    return new Parts(UUID.randomUUID(), UUID.randomUUID(), null);
  }

  static OrderItem add(Offer offer) {
    return add(offer, parts());
  }

  static OrderItem add(Offer offer, Parts parts) {
    return item(OrderAction.ADD, offer, null, parts, Start.NOW, null);
  }

  static OrderItem broadband(String access) {
    return add(FIBRE, new Parts(null, null, access));
  }

  static OrderItem addOn(Subscription line) {
    return item(OrderAction.ADD, EXTRA_DATA, line, OrderItem.NO_PARTS, Start.NOW, null);
  }

  static OrderItem change(Subscription line, Offer offer, Start start) {
    return item(OrderAction.MODIFY, offer, line, OrderItem.NO_PARTS, start, null);
  }

  static OrderItem same(Subscription line) {
    return item(OrderAction.NO_CHANGE, null, line, OrderItem.NO_PARTS, Start.NOW, null);
  }

  static OrderItem end(Subscription line, LocalDate on) {
    return item(
        OrderAction.DELETE,
        null,
        line,
        OrderItem.NO_PARTS,
        on == null ? Start.NOW : Start.ON_DATE,
        on);
  }

  private static OrderItem item(
      OrderAction action, Offer offer, Subscription line, Parts parts, Start start, LocalDate on) {
    return new OrderItem(
        UUID.randomUUID(),
        action,
        offer == null ? null : offer.versionId(),
        line == null ? null : line.id(),
        parts,
        start,
        on);
  }

  static OrderScene scene(
      AccountKind kind,
      boolean ofAge,
      Set<UUID> held,
      List<Subscription> lines,
      Instant now,
      OrderItem... items) {
    Set<UUID> all =
        Arrays.stream(items)
            .flatMap(
                item ->
                    Stream.of(item.parts().numberId(), item.parts().simId())
                        .filter(Objects::nonNull))
            .collect(Collectors.toSet());
    return scene(account(kind, 1), ofAge, held == null ? all : held, lines, now);
  }

  static OrderScene scene(
      BillingAccount account,
      boolean ofAge,
      Set<UUID> held,
      List<Subscription> lines,
      Instant now) {
    return new OrderScene(
        account, SalesChannel.STAFF, ofAge, lines, OFFERS, held, Set.of("TAKEN-1"), now);
  }

  static BillingAccount account(AccountKind kind, int cycleDay) {
    return new BillingAccount(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "Mira Thorne",
        1,
        "LK-100001",
        kind,
        "EUR",
        "Europe/Berlin",
        cycleDay,
        null,
        null,
        null,
        14,
        new BigDecimal("200.00"),
        CustomerSegment.CONSUMER,
        Risk.LOW,
        AccountState.OPEN,
        START,
        null);
  }

  private static final Map<UUID, OfferVersion> OFFERS =
      Stream.of(
              version(FIELD_20, "MB-50", "20.00", null),
              version(FIELD_35, "MB-300", "35.00", null),
              version(Lines.offer("LK-POST-50"), "MB-300", "50.00", null),
              version(EXTRA_LINE, "MB-300", "10.00", null),
              version(Lines.offer("A", "B"), "MB-300", "1.00", null),
              version(Lines.offer("B", "A"), "MB-300", "1.00", null),
              version(Lines.offer("SELF", "SELF"), "MB-300", "1.00", null),
              version(FIBRE, "FB-250", "29.99", "49.00"),
              version(POCKET, "MB-50", "10.00", null),
              version(OLD_POCKET, "MB-50", "5.00", null),
              version(EXTRA_DATA, null, null, "4.99"))
          .collect(Collectors.toMap(OfferVersion::id, Function.identity()));

  static OfferVersion version(Offer offer, String speed, String monthly, String once) {
    OfferTerms terms =
        new OfferTerms(
            offer.name(),
            "",
            speed,
            START,
            List.of(SalesChannel.values()),
            List.of(CustomerSegment.values()),
            offer.requiresCodes(),
            price(monthly),
            price(once),
            List.of(),
            List.of());
    return new OfferVersion(
        offer.versionId(),
        UUID.randomUUID(),
        offer.code(),
        offer.kind(),
        1,
        OfferVersion.State.PUBLISHED,
        1,
        "EUR",
        terms,
        null,
        "lena.catalog",
        START,
        null);
  }

  private static FixedPrice price(String amount) {
    return amount == null ? null : new FixedPrice(new BigDecimal(amount), "DEMO-STD");
  }
}
