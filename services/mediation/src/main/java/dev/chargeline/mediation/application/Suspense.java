package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Intake.Outcome;
import dev.chargeline.mediation.application.Intake.Result;
import dev.chargeline.mediation.domain.FileLine;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.mediation.domain.UsageFact;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.web.Csv;
import dev.chargeline.platform.web.Rounds;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Suspense {

  public record Item(
      UUID id,
      String source,
      UUID fileId,
      String fileName,
      Suspicion reason,
      String recordId,
      String ratingGroup,
      String start,
      String units,
      String state,
      int attempts,
      Instant nextTryAt,
      Instant receivedAt) {}

  public record Detail(Item item, Usage raw, Fix fix) {}

  public record Group(Suspicion reason, long records, Instant oldest) {}

  public record Repaired(long accepted, long duplicate, long suspended) {

    Repaired and(Repaired other) {
      return new Repaired(
          accepted + other.accepted, duplicate + other.duplicate, suspended + other.suspended);
    }
  }

  private static final Repaired NOTHING = new Repaired(0, 0, 0);
  private static final Pattern GROUP = Pattern.compile("[0-9]{1,9}");
  private static final int LONGEST_IDENTIFIER = 40;

  private final SuspenseTable table;
  private final Intake intake;
  private final Audit audit;
  private final Rounds rounds;
  private final TransactionTemplate transaction;
  private final Clock clock;

  Suspense(
      SuspenseTable table,
      Intake intake,
      Audit audit,
      Rounds rounds,
      TransactionTemplate transaction,
      Clock clock) {
    this.table = table;
    this.intake = intake;
    this.audit = audit;
    this.rounds = rounds;
    this.transaction = transaction;
    this.clock = clock;
  }

  public List<Item> page(Suspicion reason, UUID before, int size) {
    return transaction.execute(status -> table.page(reason, before, size));
  }

  public List<Group> groups() {
    return transaction.execute(status -> table.groups());
  }

  public Detail read(UUID id) {
    return transaction.execute(
        status -> {
          Detail detail =
              table.read(id).orElseThrow(() -> new MediationRefused(Reason.SUSPENSE_UNKNOWN));
          audit.record(Change.of("suspense.read", "suspense-record", id.toString()));
          return detail;
        });
  }

  public String export(Suspicion reason) {
    return transaction.execute(
        status -> {
          audit.record(
              Change.of("suspense.export", "suspense", reason == null ? "all" : reason.name()));
          return Csv.BYTE_ORDER_MARK
              + Csv.line(
                  Stream.of(
                      "Record",
                      "Source",
                      "File",
                      "Reason",
                      "Rating group",
                      "Start",
                      "Units",
                      "State",
                      "Received"))
              + table.page(reason, null, Choice.MOST).stream()
                  .map(Suspense::line)
                  .collect(Collectors.joining());
        });
  }

  private static String line(Item item) {
    return Csv.line(
        Stream.of(
                item.recordId(),
                item.source(),
                item.fileName(),
                item.reason().name(),
                item.ratingGroup(),
                item.start(),
                item.units(),
                item.state(),
                item.receivedAt().toString())
            .map(cell -> cell == null ? "" : cell));
  }

  public Repaired reprocess(Choice choice, Fix fix) {
    if (!fix.isEmpty() && (choice.ids().isEmpty() || !isReadable(fix))) {
      throw new MediationRefused(Reason.FIX_INVALID);
    }
    List<UUID> ids = transaction.execute(status -> table.open(choice));
    if (ids.isEmpty()) {
      throw new MediationRefused(Reason.NOTHING_CHOSEN);
    }
    Repaired sum = NOTHING;
    for (int from = 0; from < ids.size(); from += UsageFiles.CHUNK) {
      List<UUID> some = ids.subList(from, Math.min(ids.size(), from + UsageFiles.CHUNK));
      sum =
          sum.and(
              transaction.execute(
                  status -> {
                    Repaired repaired = again(some, fix, null);
                    audit.record(entry(choice, fix, repaired));
                    return repaired;
                  }));
    }
    return sum;
  }

  private Repaired again(List<UUID> ids, Fix fix, Instant dueAt) {
    List<Entry> entries = table.locked(ids, fix, dueAt);
    if (entries.isEmpty()) {
      return NOTHING;
    }
    Map<Result, Long> results =
        intake.take(entries).stream()
            .collect(Collectors.groupingBy(Outcome::result, Collectors.counting()));
    return new Repaired(
        results.getOrDefault(Result.ACCEPTED, 0L),
        results.getOrDefault(Result.DUPLICATE, 0L),
        results.getOrDefault(Result.SUSPENDED, 0L));
  }

  private static Change entry(Choice choice, Fix fix, Repaired repaired) {
    Map<String, Object> now = new HashMap<>();
    now.put("accepted", repaired.accepted());
    now.put("duplicate", repaired.duplicate());
    now.put("suspended", repaired.suspended());
    if (fix.identifierKind() != null) {
      now.put("identifierKind", fix.identifierKind());
    }
    if (fix.identifier() != null) {
      now.put("identifier", new Change.Secret(fix.identifier()));
    }
    if (fix.ratingGroup() != null) {
      now.put("ratingGroup", fix.ratingGroup());
    }
    return Change.of("suspense.reprocess", "suspense-record", choice.subject()).to(now);
  }

  private static boolean isReadable(Fix fix) {
    return (fix.identifierKind() == null) == (fix.identifier() == null)
        && (fix.identifierKind() == null
            || UsageFact.IDENTIFIER_KINDS.contains(fix.identifierKind())
                && fix.identifier().length() <= LONGEST_IDENTIFIER
                && !fix.identifier().isBlank()
                && FileLine.isPlain(fix.identifier()))
        && (fix.ratingGroup() == null || GROUP.matcher(fix.ratingGroup()).matches());
  }

  public void retry() {
    Instant now = clock.instant();
    rounds.<Boolean>work("retries of suspense", more -> retried(now));
  }

  private Boolean retried(Instant now) {
    List<UUID> due = new ArrayList<>(transaction.execute(status -> table.due(now)));
    if (due.isEmpty()) {
      return null;
    }
    transaction.executeWithoutResult(status -> again(due, Fix.NONE, now));
    return Boolean.TRUE;
  }
}
