package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.Decomposition.Part;
import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineItem.Role;
import dev.chargeline.commerce.domain.OrderItem.Start;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public final class SubmitRules {

  public record Result(List<Fault> faults, List<Part> parts) {}

  private static final String OFFER = "/offeringVersionId";
  private static final String LINE = "/subscriptionId";

  private final OrderScene scene;
  private final List<OrderItem> items;
  private final Map<UUID, Subscription> after = new LinkedHashMap<>();
  private final Set<String> accesses;
  private final List<Fault> faults = new ArrayList<>();
  private boolean allApplied = true;

  private SubmitRules(OrderScene scene, List<OrderItem> items) {
    this.scene = scene;
    this.items = items;
    this.accesses = new HashSet<>(scene.takenAccesses());
    scene.lines().forEach(line -> after.put(line.id(), line));
  }

  public static Result check(OrderScene scene, List<OrderItem> items) {
    return new SubmitRules(scene, items).check();
  }

  private Result check() {
    if (items.isEmpty()) {
      faults.add(new Fault("order.empty", "/items", "An order has at least one item."));
    } else if (items.stream().allMatch(item -> item.action() == OrderAction.NO_CHANGE)) {
      faults.add(new Fault("order.nothing-to-change", "/items", "This order changes nothing."));
    }
    age();
    for (int place = 0; place < items.size(); place++) {
      apply(place, items.get(place));
    }
    if (allApplied) {
      needs();
    }
    if (!faults.isEmpty()) {
      return new Result(List.copyOf(faults), List.of());
    }
    List<Part> parts = items.stream().map(this::part).toList();
    circles(Decomposition.inACircle(parts));
    return new Result(List.copyOf(faults), parts);
  }

  private void age() {
    if (!scene.ofAge()
        && scene.account().kind() == AccountKind.POSTPAID
        && items.stream().anyMatch(OrderItem::addsALine)) {
      faults.add(
          new Fault(
              "customer.too-young",
              "/accountId",
              "A person under 18 cannot get a line that is billed afterwards."));
    }
  }

  private void apply(int place, OrderItem item) {
    if (item.addsALine()) {
      newLine(place, item);
      return;
    }
    if (scene.line(item.lineId()).filter(line -> !line.state().isOver()).isEmpty()) {
      refuse(place, new Fault("line.unknown", LINE, "This account has no such line."));
      return;
    }
    if (item.action() == OrderAction.NO_CHANGE) {
      return;
    }
    if (isTaken(place, item)) {
      refuse(place, new Fault("line.twice", LINE, "Another item changes this line already."));
      return;
    }
    Subscription line = after.get(item.lineId());
    List<Fault> found = onTheLine(item, line);
    if (!found.isEmpty()) {
      found.forEach(fault -> refuse(place, fault));
      return;
    }
    try {
      after.put(line.id(), changed(item, line));
    } catch (LineRefused refused) {
      refuse(place, new Fault(codeOf(refused), LINE, refused.getMessage()));
    }
  }

  private void newLine(int place, OrderItem item) {
    OfferVersion offer = scene.offer(item);
    List<Fault> found =
        new ArrayList<>(LineRules.onANewLine(offer, item.parts(), scene.buyer(), scene.now()));
    boolean fits = found.stream().noneMatch(fault -> fault.pointer().equals(OFFER));
    if (found.isEmpty() && offer.kind() == OfferKind.BROADBAND) {
      if (!accesses.add(item.parts().accessRef())) {
        found.add(
            new Fault(
                "access.not-available", "/accessRef", "Another line already uses this access."));
      }
    } else if (fits) {
      found.addAll(holds(item));
    }
    found.forEach(fault -> faults.add(at(place, fault)));
    if (fits) {
      after.put(item.id(), running(item, offer));
    } else {
      allApplied = false;
    }
  }

  private List<Fault> holds(OrderItem item) {
    List<Fault> found = new ArrayList<>();
    if (isGone(item.parts().numberId())) {
      found.add(
          new Fault(
              "number.reservation-expired", "/numberId", "The hold on this number has ended."));
    }
    if (isGone(item.parts().simId())) {
      found.add(
          new Fault("sim.reservation-expired", "/simId", "The hold on this SIM card has ended."));
    }
    return found;
  }

  private boolean isGone(UUID resource) {
    return resource != null && !scene.held().contains(resource);
  }

  private boolean isTaken(int place, OrderItem item) {
    return items.stream()
        .limit(place)
        .filter(item::sharesTheLineOf)
        .map(OrderItem::action)
        .anyMatch(
            earlier ->
                switch (item.action()) {
                  case DELETE -> earlier != OrderAction.NO_CHANGE;
                  case MODIFY -> earlier == OrderAction.MODIFY || earlier == OrderAction.DELETE;
                  default -> earlier == OrderAction.DELETE;
                });
  }

  private List<Fault> onTheLine(OrderItem item, Subscription line) {
    OfferVersion offer = scene.offer(item);
    return switch (item.action()) {
      case ADD -> LineRules.onAnAddOn(offer, scene.buyer(), scene.now());
      case MODIFY ->
          LineRules.onAPlanChange(
              offer, line.offerAt(scene.now()).orElse(null), scene.buyer(), scene.now());
      case DELETE -> LineRules.onAnEnd(item.on(), scene.account().today(scene.now()));
      case NO_CHANGE, SET_STATE -> throw new IllegalArgumentException("not for an order in a cart");
    };
  }

  private Subscription changed(OrderItem item, Subscription line) {
    Instant now = scene.now();
    return switch (item.action()) {
      case ADD ->
          line.addOn(item.id(), Offer.of(scene.offer(item)), now, scene.nextCycle()).after();
      case MODIFY ->
          line.changeTo(item.id(), Offer.of(scene.offer(item)), now, scene.startOf(item)).after();
      case DELETE -> {
        Subscription ending = line.terminate(scene.startOf(item)).after();
        yield item.start() == Start.NOW ? ending.end(now).after() : ending;
      }
      case NO_CHANGE, SET_STATE -> line;
    };
  }

  private Subscription running(OrderItem item, OfferVersion offer) {
    return Subscription.created(
            item.id(),
            scene.account().id(),
            scene.account().customerId(),
            item.id(),
            Offer.of(offer),
            scene.now())
        .accept()
        .after()
        .activate(scene.now())
        .after();
  }

  private void needs() {
    Set<UUID> before = idsOf(OfferNeeds.unmet(scene.lines(), scene.now()));
    Set<Integer> takers = new HashSet<>();
    Set<Integer> givers = new HashSet<>();
    for (Subscription line : OfferNeeds.unmet(List.copyOf(after.values()), scene.now())) {
      List<Integer> own = places(item -> isFor(item, line) && !needsOf(item).isEmpty());
      if (!own.isEmpty()) {
        takers.addAll(own);
      } else if (!before.contains(line.id())) {
        givers.addAll(places(item -> takesAway(item, line)));
      }
    }
    IntStream.range(0, items.size())
        .forEach(
            place -> {
              if (takers.contains(place)) {
                faults.add(
                    at(
                        place,
                        new Fault(
                            "offer.dependency",
                            OFFER,
                            "This offer needs another one: "
                                + String.join(" or ", needsOf(items.get(place)))
                                + ".")));
              } else if (givers.contains(place)) {
                faults.add(
                    at(
                        place,
                        new Fault(
                            "offer.dependency", LINE, "Another offer needs what this line has.")));
              }
            });
  }

  private boolean takesAway(OrderItem item, Subscription line) {
    if (item.action() == OrderAction.ADD || item.action() == OrderAction.NO_CHANGE) {
      return false;
    }
    Set<String> needed =
        line.items().stream()
            .flatMap(part -> part.offer().requiresCodes().stream())
            .collect(Collectors.toSet());
    return scene.line(item.lineId()).orElseThrow().items().stream()
        .anyMatch(part -> part.role() == Role.MAIN && needed.contains(part.offer().code()));
  }

  private void circles(Set<UUID> inACircle) {
    places(item -> inACircle.contains(item.id()))
        .forEach(
            place ->
                faults.add(
                    at(
                        place,
                        new Fault(
                            "order.circle", OFFER, "These offers need each other in a circle."))));
  }

  private Part part(OrderItem item) {
    OfferVersion offer = scene.offer(item);
    return new Part(
        item.id(),
        item.action(),
        offer == null ? null : offer.kind(),
        item.action() == OrderAction.MODIFY && !hasTheProfileOf(offer, item),
        isPaidFromTheWallet(offer, item),
        waitsFor(item));
  }

  private boolean isPaidFromTheWallet(OfferVersion offer, OrderItem item) {
    return item.action() == OrderAction.ADD
        && scene.account().kind() == AccountKind.PREPAID
        && offer.terms().oneTimePrice() != null
        && offer.terms().oneTimePrice().amount().signum() > 0;
  }

  private boolean hasTheProfileOf(OfferVersion offer, OrderItem item) {
    return scene
        .line(item.lineId())
        .flatMap(line -> line.offerAt(scene.now()))
        .map(running -> scene.offers().get(running.versionId()))
        .filter(
            running -> Objects.equals(running.terms().speedProfile(), offer.terms().speedProfile()))
        .isPresent();
  }

  private UUID waitsFor(OrderItem item) {
    if (needsOf(item).isEmpty()) {
      return null;
    }
    Set<UUID> changed =
        items.stream()
            .filter(other -> other.action() != OrderAction.ADD)
            .map(OrderItem::lineId)
            .collect(Collectors.toSet());
    Subscription alone =
        item.addsALine()
            ? after.get(item.id())
            : changed(item, scene.line(item.lineId()).orElseThrow());
    List<Subscription> withoutTheOrder =
        Stream.concat(
                scene.lines().stream().filter(line -> !changed.contains(line.id())),
                Stream.of(alone))
            .filter(line -> line == alone || !line.id().equals(alone.id()))
            .toList();
    if (!OfferNeeds.isUnmet(alone, withoutTheOrder, scene.now())) {
      return null;
    }
    boolean isAnAddOn = scene.offer(item).kind() == OfferKind.ADDON;
    return items.stream()
        .filter(other -> other != item && other.start() == Start.NOW)
        .filter(other -> isAnAddOn == item.sharesTheLineOf(other))
        .filter(other -> gives(other, needsOf(item)))
        .map(OrderItem::id)
        .findFirst()
        .orElse(null);
  }

  private boolean gives(OrderItem item, List<String> codes) {
    return Optional.ofNullable(scene.offer(item))
        .filter(offer -> offer.kind() != OfferKind.ADDON && codes.contains(offer.code()))
        .isPresent();
  }

  private List<String> needsOf(OrderItem item) {
    OfferVersion offer = scene.offer(item);
    return offer == null ? List.of() : offer.terms().requiresCodes();
  }

  private static boolean isFor(OrderItem item, Subscription line) {
    return line.id().equals(item.addsALine() ? item.id() : item.lineId());
  }

  private List<Integer> places(Predicate<OrderItem> which) {
    return IntStream.range(0, items.size())
        .filter(place -> which.test(items.get(place)))
        .boxed()
        .toList();
  }

  private void refuse(int place, Fault fault) {
    faults.add(at(place, fault));
    allApplied = false;
  }

  private static Fault at(int place, Fault fault) {
    return new Fault(fault.code(), "/items/" + place + fault.pointer(), fault.detail());
  }

  private static String codeOf(LineRefused refused) {
    return switch (refused.reason()) {
      case CHANGE_WAITS -> "line.change-waiting";
      case TOO_MANY_ADDONS -> "line.too-many-addons";
      default -> "line.not-allowed";
    };
  }

  private static Set<UUID> idsOf(List<Subscription> lines) {
    return lines.stream().map(Subscription::id).collect(Collectors.toSet());
  }
}
