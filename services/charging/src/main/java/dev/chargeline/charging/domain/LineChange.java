package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Line.Item;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record LineChange(UUID accountId, UUID lineId, State before, State after) {

  public record State(boolean ended, boolean barred, List<Item> items) {

    private Set<Item> runningAt(Instant now) {
      return items.stream()
          .filter(item -> item.isRunningAt(now))
          .map(item -> new Item(item.itemId(), item.role(), item.offeringVersionId(), null, null))
          .collect(Collectors.toSet());
    }
  }

  public Optional<Notice> notice(Instant now) {
    if (before == null) {
      return Optional.empty();
    }
    if (after.ended()) {
      return before.ended() ? Optional.empty() : Optional.of(Notice.LINE_ENDED);
    }
    if (after.barred()) {
      return before.barred() ? Optional.empty() : Optional.of(Notice.LINE_BARRED);
    }
    return before.runningAt(now).equals(after.runningAt(now))
        ? Optional.empty()
        : Optional.of(Notice.OFFERS_CHANGED);
  }
}
