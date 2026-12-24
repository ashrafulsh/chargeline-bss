package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineItem.Role;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

public final class OfferNeeds {

  private OfferNeeds() {}

  public static List<Subscription> unmet(List<Subscription> lines, Instant now) {
    return lines.stream()
        .filter(line -> !line.state().isOver())
        .filter(line -> isUnmet(line, lines, now))
        .toList();
  }

  static boolean isUnmet(Subscription line, List<Subscription> lines, Instant now) {
    return line.items().stream().anyMatch(item -> lacks(item, line, lines, now));
  }

  private static boolean lacks(
      LineItem item, Subscription line, List<Subscription> lines, Instant now) {
    if (item.offer().requiresCodes().isEmpty() || item.isOverAt(now)) {
      return false;
    }
    List<LineItem> providers =
        (item.role() == Role.ADDON ? Stream.of(line) : others(line, lines))
            .flatMap(OfferNeeds::untilTheLineEnds)
            .filter(plan -> plan.role() == Role.MAIN)
            .filter(plan -> item.offer().requiresCodes().contains(plan.offer().code()))
            .toList();
    LineItem need = untilTheLineEnds(item, line);
    Instant covered = need.from().isBefore(now) ? now : need.from();
    while (covered.isBefore(endOf(need))) {
      Instant from = covered;
      covered =
          providers.stream()
              .filter(plan -> plan.runsAt(from))
              .map(OfferNeeds::endOf)
              .max(Instant::compareTo)
              .orElse(Instant.MIN);
      if (covered.equals(Instant.MIN)) {
        return true;
      }
    }
    return false;
  }

  private static Stream<Subscription> others(Subscription line, List<Subscription> lines) {
    return lines.stream().filter(other -> other.state().isLive() && !other.id().equals(line.id()));
  }

  private static Stream<LineItem> untilTheLineEnds(Subscription line) {
    return line.items().stream().map(item -> untilTheLineEnds(item, line));
  }

  private static LineItem untilTheLineEnds(LineItem item, Subscription line) {
    return line.terminateAt() == null ? item : item.endingAt(line.terminateAt());
  }

  private static Instant endOf(LineItem item) {
    return item.to() == null ? Instant.MAX : item.to();
  }
}
