package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Intake.Outcome;
import dev.chargeline.mediation.application.Intake.Result;
import dev.chargeline.mediation.domain.FileLine;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class EventBatches {

  public record Answer(String recordId, String part, Result result, Suspicion reason) {}

  private static final int LONGEST_TEXT = 200;

  private final UsageTable usage;
  private final Intake intake;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Clock clock;

  EventBatches(
      UsageTable usage, Intake intake, Audit audit, TransactionTemplate transaction, Clock clock) {
    this.usage = usage;
    this.intake = intake;
    this.audit = audit;
    this.transaction = transaction;
    this.clock = clock;
  }

  public List<Answer> take(String source, List<Usage> records) {
    if (records.isEmpty() || records.size() > UsageFiles.CHUNK) {
      throw new MediationRefused(Reason.BATCH_SIZE);
    }
    if (!records.stream().flatMap(EventBatches::texts).allMatch(EventBatches::isShort)) {
      throw new MediationRefused(Reason.BATCH_TEXT);
    }
    return transaction.execute(status -> taken(source, records));
  }

  private List<Answer> taken(String code, List<Usage> records) {
    var source =
        usage.lockedSource(code).orElseThrow(() -> new MediationRefused(Reason.SOURCE_UNKNOWN));
    Instant now = clock.instant();
    usage.isHeard(source.id(), now);
    List<Outcome> outcomes =
        intake.take(
            records.stream().map(record -> Entry.fresh(source, null, record, now)).toList());
    audit.record(
        Change.of("usage-events.receive", "usage-source", code)
            .to(
                Map.of(
                    "records", records.size(),
                    "accepted",
                        outcomes.stream()
                            .filter(outcome -> outcome.result() == Result.ACCEPTED)
                            .count())));
    return outcomes.stream()
        .map(
            outcome ->
                new Answer(
                    outcome.entry().raw().recordId(),
                    outcome.entry().raw().part(),
                    outcome.result(),
                    outcome.reason()))
        .toList();
  }

  private static boolean isShort(String text) {
    return text.length() <= LONGEST_TEXT && FileLine.isPlain(text);
  }

  private static Stream<String> texts(Usage record) {
    return Stream.of(
        record.recordId(),
        record.identifierKind(),
        record.identifier(),
        record.ratingGroup(),
        record.start(),
        record.seconds(),
        record.uplink(),
        record.downlink(),
        record.otherUnits(),
        record.network(),
        record.chargingId(),
        record.part(),
        record.last());
  }
}
