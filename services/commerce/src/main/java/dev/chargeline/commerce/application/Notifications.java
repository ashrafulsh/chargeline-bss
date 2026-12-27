package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.MessageSink.Letter;
import dev.chargeline.commerce.application.NotificationTable.Due;
import dev.chargeline.commerce.application.NotificationTable.Outcome;
import dev.chargeline.commerce.application.NotificationTable.Place;
import dev.chargeline.commerce.application.NotificationTable.Planned;
import dev.chargeline.commerce.application.NotificationTable.Scene;
import dev.chargeline.commerce.application.NotificationTable.Waiting;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.application.Templates.Template;
import dev.chargeline.commerce.domain.ContactValue;
import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.commerce.domain.MessageText;
import dev.chargeline.commerce.domain.QuietHours;
import dev.chargeline.commerce.domain.ValueMissing;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Notifications {

  public enum State {
    PLANNED,
    QUEUED,
    SENT,
    FAILED,
    SUPPRESSED
  }

  public record Wish(
      UUID eventId,
      UUID accountId,
      String type,
      Instant happenedAt,
      Function<ZoneId, Map<String, String>> values) {

    private String key() {
      return eventId + ":" + type;
    }
  }

  public record Entry(
      UUID id,
      String type,
      MessageChannel channel,
      State state,
      String reason,
      String preview,
      int attempts,
      int templateVersion,
      Instant createdAt,
      Instant sendAfter,
      Instant sentAt) {}

  public record Job(UUID notificationId) {}

  public static final JobQueue QUEUE =
      new JobQueue("notification.send", Duration.ofSeconds(10), Duration.ofMinutes(10), 100);
  public static final JobQueue URGENT_QUEUE =
      new JobQueue("notification.urgent", Duration.ofSeconds(10), Duration.ofMinutes(10), 100);

  static final int MOST_TRIES = 6;

  private static final Logger LOG = LoggerFactory.getLogger(Notifications.class);
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int MOST_A_DAY = 10;
  private static final int LONGEST_PREVIEW = 80;
  private static final int AT_ONCE = 500;
  private static final String HIDDEN = "…";
  private static final Duration TOO_OLD = Duration.ofHours(24);
  private static final Duration LOST = Duration.ofHours(1);
  private static final int[] MINUTES_TO_WAIT = {1, 2, 4, 8, 10};
  private static final List<MessageChannel> URGENT =
      List.of(MessageChannel.SMS, MessageChannel.EMAIL);
  private static final List<MessageChannel> CALM = URGENT.reversed();

  private record Ready(Waiting row, Optional<String> address) {}

  private final NotificationTable table;
  private final Templates templates;
  private final AccountTable accounts;
  private final PrivateValues secrets;
  private final MessageSink sink;
  private final TenantDirectory operators;
  private final Outbox outbox;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final MeterRegistry metrics;
  private final boolean isOn;

  Notifications(
      NotificationTable table,
      Templates templates,
      AccountTable accounts,
      PrivateValues secrets,
      MessageSink sink,
      TenantDirectory operators,
      Outbox outbox,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics,
      @Value("${chargeline.notifications.enabled}") boolean isOn) {
    this.table = table;
    this.templates = templates;
    this.accounts = accounts;
    this.secrets = secrets;
    this.sink = sink;
    this.operators = operators;
    this.outbox = outbox;
    this.transaction = transaction;
    this.clock = clock;
    this.metrics = metrics;
    this.isOn = isOn;
    for (MessageTypes.Type type : MessageTypes.all()) {
      counted(type.type(), State.SENT);
      counted(type.type(), State.FAILED);
      counted(type.type(), State.SUPPRESSED);
    }
  }

  public List<Entry> page(UUID account, Person person, UUID before, int size) {
    return transaction.execute(
        status -> {
          accounts
              .account(account)
              .filter(found -> person.mayOpen(found.customerId()))
              .orElseThrow(() -> new CustomerRefused(CustomerRefused.Reason.UNKNOWN));
          return table.page(account, before, size);
        });
  }

  public void plan(List<Wish> wishes) {
    if (isOn && !wishes.isEmpty()) {
      transaction.executeWithoutResult(status -> planned(wishes));
    }
  }

  private void planned(List<Wish> wishes) {
    Instant now = now();
    Set<UUID> concerned = wishes.stream().map(Wish::accountId).collect(Collectors.toSet());
    table.lock(concerned);
    Scene scene =
        table.scene(
            concerned,
            wishes.stream().map(Wish::key).toList(),
            LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(1));
    Map<UUID, Place> places =
        scene.places().stream().collect(Collectors.toMap(Place::id, Function.identity()));
    List<Template> texts = templates.active();
    Set<String> known = new HashSet<>(scene.known());
    Map<UUID, Map<LocalDate, Integer>> days = new HashMap<>();
    List<Planned> rows = new ArrayList<>();
    for (Wish wish : wishes) {
      Place place = places.get(wish.accountId());
      if (place == null) {
        LOG.error("No message {}: there is no account {}", wish.type(), wish.accountId());
      } else if (known.add(wish.key())) {
        rows.add(
            row(
                wish,
                place,
                scene.operator(),
                texts,
                days.computeIfAbsent(place.id(), one -> new HashMap<>(place.days())),
                now));
      }
    }
    if (rows.isEmpty()) {
      return;
    }
    Set<UUID> added = table.insert(rows, now);
    List<Planned> fresh = rows.stream().filter(row -> added.contains(row.id())).toList();
    enqueue(
        fresh.stream()
            .filter(row -> State.QUEUED.name().equals(row.state()))
            .map(row -> new Due(row.id(), row.type()))
            .toList());
    fresh.stream()
        .filter(row -> row.reason() != null)
        .forEach(row -> counted(row.type(), State.valueOf(row.state())).increment());
  }

  private static Planned row(
      Wish wish,
      Place place,
      String operator,
      List<Template> texts,
      Map<LocalDate, Integer> days,
      Instant now) {
    Template text = textFor(wish.type(), place, texts);
    Instant due = text.urgent() ? now : QuietHours.after(now, place.zone());
    LocalDate day = LocalDate.ofInstant(due, place.zone());
    Map<String, String> values = wish.values().apply(place.zone());
    String preview = preview(text, values, operator);
    boolean isLimited = !text.urgent() && !text.noDailyLimit();
    State state = due.isAfter(now) ? State.PLANNED : State.QUEUED;
    String reason = null;
    if (wish.happenedAt().plus(TOO_OLD).isBefore(now)) {
      state = State.SUPPRESSED;
      reason = "TOO_OLD";
    } else if (!place.contacts().contains(text.channel().contact())) {
      state = State.FAILED;
      reason = "NO_ADDRESS";
    } else if (preview == null) {
      state = State.FAILED;
      reason = "VALUE_MISSING";
    } else if (isLimited && days.getOrDefault(day, 0) >= MOST_A_DAY) {
      state = State.SUPPRESSED;
      reason = "DAILY_LIMIT";
    }
    boolean counts = isLimited && reason == null;
    if (counts) {
      days.merge(day, 1, Integer::sum);
    }
    return new Planned(
        Uuid7.at(now),
        place.id(),
        place.customerId(),
        wish.type(),
        text.channel(),
        wish.key(),
        text.id(),
        text.version(),
        values,
        preview,
        state.name(),
        reason,
        day,
        counts,
        due,
        state == State.QUEUED ? now.plus(LOST) : due);
  }

  private static Template textFor(String type, Place place, List<Template> texts) {
    Map<MessageChannel, Template> possible =
        texts.stream()
            .filter(text -> text.type().equals(type) && text.language().equals(Templates.LANGUAGE))
            .collect(Collectors.toMap(Template::channel, Function.identity()));
    List<MessageChannel> order = MessageTypes.known(type).urgent() ? URGENT : CALM;
    return order.stream()
        .filter(channel -> place.contacts().contains(channel.contact()))
        .map(possible::get)
        .filter(text -> text != null)
        .findFirst()
        .orElseGet(() -> possible.values().iterator().next());
  }

  private static String preview(Template text, Map<String, String> values, String operator) {
    try {
      String shown =
          MessageText.rendered(text.body(), everything(values, HIDDEN, operator))
              .replaceAll("\\s+", " ");
      return shown.codePointCount(0, shown.length()) <= LONGEST_PREVIEW
          ? shown
          : shown.substring(0, shown.offsetByCodePoints(0, LONGEST_PREVIEW - 1)) + HIDDEN;
    } catch (ValueMissing missing) {
      LOG.error("Message {} has a gap: {}", text.type(), missing.getMessage());
      return null;
    }
  }

  private static Map<String, String> everything(
      Map<String, String> values, String customer, String operator) {
    Map<String, String> all = new HashMap<>(values);
    all.put(MessageTypes.CUSTOMER, customer);
    all.put(MessageTypes.OPERATOR, operator);
    return all;
  }

  private void enqueue(List<Due> due) {
    due.stream()
        .collect(
            Collectors.groupingBy(
                one -> MessageTypes.known(one.type()).urgent() ? URGENT_QUEUE : QUEUE))
        .forEach(
            (queue, rows) ->
                outbox.enqueue(
                    queue,
                    rows.stream()
                        .map(
                            row ->
                                new Message(
                                    row.id().toString(),
                                    "notification.wanted",
                                    1,
                                    new Job(row.id())))
                        .toList()));
  }

  public void sendWhatIsDue() {
    if (!isOn) {
      return;
    }
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      UUID one = operator.get();
      try {
        TenantContext.call(
            one,
            () -> {
              queueWhatIsDue();
              return null;
            });
      } catch (RuntimeException failed) {
        LOG.error("The messages of operator {} wait for the next minute", one, failed);
      }
    }
  }

  private void queueWhatIsDue() {
    boolean more = true;
    while (more) {
      more =
          transaction.execute(
              status -> {
                Instant now = now();
                List<Due> due = table.queueDue(now, now.plus(LOST), AT_ONCE);
                enqueue(due);
                return due.size() == AT_ONCE;
              });
    }
  }

  public void deliver(UUID id) {
    Ready ready = transaction.execute(status -> table.waiting(id).map(this::opened).orElse(null));
    if (ready != null) {
      deliver(ready);
    }
  }

  private Ready opened(Waiting row) {
    Optional<String> address =
        row.contact() == null
            ? Optional.empty()
            : secrets.ifReadable(() -> secrets.contact(row.contact())).map(ContactValue::text);
    return new Ready(row, address);
  }

  private void deliver(Ready ready) {
    Waiting row = ready.row();
    Instant now = now();
    if (row.dueAt().plus(TOO_OLD).isBefore(now)) {
      finish(row, new Outcome(State.SUPPRESSED, "TOO_OLD", row.attempts(), null, null, null));
      return;
    }
    Instant allowed = row.urgent() ? now : QuietHours.after(now, row.zone());
    if (allowed.isAfter(now)) {
      finish(row, new Outcome(State.PLANNED, null, row.attempts(), allowed, null, null));
      return;
    }
    if (ready.address().isEmpty()) {
      fail(row, row.contact() == null ? "NO_ADDRESS" : "ADDRESS_UNREADABLE", row.attempts());
      return;
    }
    Letter letter;
    try {
      letter = letter(row, ready.address().get());
    } catch (ValueMissing missing) {
      LOG.error("Notification {} has a gap: {}", row.id(), missing.getMessage());
      fail(row, "VALUE_MISSING", row.attempts());
      return;
    }
    int tries = row.attempts() + 1;
    try {
      String reference = sink.send(letter);
      finish(row, new Outcome(State.SENT, null, tries, null, now(), reference));
    } catch (MessageSink.Refused refused) {
      LOG.warn("Notification {} is refused: {}", row.id(), refused.getMessage());
      fail(row, "REFUSED", tries);
    } catch (MessageSink.Unheard unheard) {
      LOG.warn("Notification {}, try {}: {}", row.id(), tries, unheard.getMessage());
      if (tries >= MOST_TRIES) {
        fail(row, "PROVIDER_AWAY", tries);
      } else {
        Instant later = now().plus(Duration.ofMinutes(MINUTES_TO_WAIT[tries - 1]));
        Instant next = row.urgent() ? later : QuietHours.after(later, row.zone());
        finish(row, new Outcome(State.PLANNED, null, tries, next, null, null));
      }
    }
  }

  private static Letter letter(Waiting row, String address) {
    Map<String, String> values = everything(row.params(), row.customer(), row.operator());
    return new Letter(
        row.id(),
        row.channel(),
        address,
        row.subject() == null ? null : MessageText.rendered(row.subject(), values),
        MessageText.rendered(row.body(), values));
  }

  private void fail(Waiting row, String reason, int tries) {
    finish(row, new Outcome(State.FAILED, reason, tries, null, null, null));
  }

  private void finish(Waiting row, Outcome outcome) {
    boolean isSaved = transaction.execute(status -> table.save(row.id(), outcome));
    if (isSaved && outcome.state() != State.PLANNED) {
      counted(row.type(), outcome.state()).increment();
    }
    if (isSaved && outcome.sentAt() != null) {
      metrics
          .timer("cl.notification.delay")
          .record(Duration.between(row.dueAt(), outcome.sentAt()).abs());
    }
  }

  private Counter counted(String type, State result) {
    return metrics.counter("cl.notifications", "type", type, "result", result.name());
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
