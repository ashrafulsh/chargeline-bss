package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.TaskKind.APPLY_CHANGE;
import static dev.chargeline.commerce.domain.TaskKind.APPLY_STATE;
import static dev.chargeline.commerce.domain.TaskKind.COLLECT_PREPAID;
import static dev.chargeline.commerce.domain.TaskKind.CONFIRM_ACTIVE;
import static dev.chargeline.commerce.domain.TaskKind.CONFIRM_TERMINATED;
import static dev.chargeline.commerce.domain.TaskKind.CREATE_SUBSCRIPTION;
import static dev.chargeline.commerce.domain.TaskKind.NETWORK_ACTIVATE;
import static dev.chargeline.commerce.domain.TaskKind.NETWORK_DEACTIVATE;
import static dev.chargeline.commerce.domain.TaskKind.NETWORK_MODIFY;
import static dev.chargeline.commerce.domain.TaskKind.NETWORK_SET_STATE;
import static dev.chargeline.commerce.domain.TaskKind.NOTIFY;
import static dev.chargeline.commerce.domain.TaskKind.RELEASE_RESOURCES;
import static dev.chargeline.commerce.domain.TaskKind.RESERVE_RESOURCES;

import dev.chargeline.commerce.domain.OrderTask.State;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class Decomposition {

  public record Part(
      UUID item,
      OrderAction action,
      OfferKind offer,
      boolean otherProfile,
      boolean paidFromTheWallet,
      UUID waitsFor) {}

  private static final Set<TaskKind> STARTS_THE_OFFER =
      Set.of(CREATE_SUBSCRIPTION, COLLECT_PREPAID, APPLY_CHANGE);

  private Decomposition() {}

  public static List<OrderTask> of(List<Part> parts, Supplier<UUID> ids) {
    Map<UUID, UUID> works = new HashMap<>();
    Map<UUID, List<UUID>> tasks = new HashMap<>();
    for (Part part : parts) {
      List<TaskKind> kinds = kindsOf(part);
      List<UUID> own = kinds.stream().map(kind -> ids.get()).toList();
      tasks.put(part.item(), own);
      if (kinds.contains(CONFIRM_ACTIVE)) {
        works.put(part.item(), own.get(kinds.indexOf(CONFIRM_ACTIVE)));
      } else if (kinds.contains(APPLY_CHANGE)) {
        works.put(part.item(), own.get(kinds.indexOf(APPLY_CHANGE)));
      }
    }
    List<OrderTask> plan = new ArrayList<>();
    for (Part part : parts) {
      List<TaskKind> kinds = kindsOf(part);
      List<UUID> own = tasks.get(part.item());
      int start = startOf(kinds);
      for (int place = 0; place < kinds.size(); place++) {
        List<UUID> before = new ArrayList<>(place == 0 ? List.of() : own.subList(place - 1, place));
        if (part.waitsFor() != null && place == start) {
          before.add(works.get(part.waitsFor()));
        }
        plan.add(
            new OrderTask(
                own.get(place),
                part.item(),
                kinds.get(place),
                before.isEmpty() ? State.READY : State.PENDING,
                List.copyOf(before)));
      }
    }
    return List.copyOf(plan);
  }

  private static int startOf(List<TaskKind> kinds) {
    int start = 0;
    while (start < kinds.size() && !STARTS_THE_OFFER.contains(kinds.get(start))) {
      start++;
    }
    return start;
  }

  public static Set<UUID> inACircle(List<Part> parts) {
    Map<UUID, UUID> waits =
        parts.stream()
            .filter(part -> part.waitsFor() != null)
            .collect(Collectors.toMap(Part::item, Part::waitsFor));
    return waits.keySet().stream()
        .filter(item -> comesBackTo(item, waits))
        .collect(Collectors.toSet());
  }

  private static boolean comesBackTo(UUID item, Map<UUID, UUID> waits) {
    Set<UUID> seen = new HashSet<>();
    UUID next = waits.get(item);
    while (next != null && seen.add(next)) {
      if (next.equals(item)) {
        return true;
      }
      next = waits.get(next);
    }
    return false;
  }

  private static List<TaskKind> kindsOf(Part part) {
    List<TaskKind> kinds = kindsWithoutPayment(part);
    if (!part.paidFromTheWallet()) {
      return kinds;
    }
    List<TaskKind> paid = new ArrayList<>(kinds);
    paid.add(kinds.indexOf(CREATE_SUBSCRIPTION) + 1, COLLECT_PREPAID);
    return List.copyOf(paid);
  }

  private static List<TaskKind> kindsWithoutPayment(Part part) {
    return switch (part.action()) {
      case ADD ->
          switch (part.offer()) {
            case POSTPAID, PREPAID ->
                List.of(
                    RESERVE_RESOURCES,
                    CREATE_SUBSCRIPTION,
                    NETWORK_ACTIVATE,
                    CONFIRM_ACTIVE,
                    NOTIFY);
            case BROADBAND ->
                List.of(CREATE_SUBSCRIPTION, NETWORK_ACTIVATE, CONFIRM_ACTIVE, NOTIFY);
            case ADDON -> List.of(APPLY_CHANGE, NOTIFY);
          };
      case MODIFY ->
          part.otherProfile()
              ? List.of(NETWORK_MODIFY, APPLY_CHANGE, NOTIFY)
              : List.of(APPLY_CHANGE, NOTIFY);
      case DELETE -> List.of(NETWORK_DEACTIVATE, CONFIRM_TERMINATED, RELEASE_RESOURCES, NOTIFY);
      case SET_STATE -> List.of(APPLY_STATE, NETWORK_SET_STATE, NOTIFY);
      case NO_CHANGE -> List.of();
    };
  }
}
