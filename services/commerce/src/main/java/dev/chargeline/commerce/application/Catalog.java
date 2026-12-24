package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.OfferKind;
import dev.chargeline.commerce.domain.OfferRefused;
import dev.chargeline.commerce.domain.OfferRefused.Reason;
import dev.chargeline.commerce.domain.OfferRules;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.OfferVersion.Sale;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Catalog {

  public record Listed(
      UUID id,
      String code,
      OfferKind kind,
      String currency,
      String name,
      BigDecimal monthlyPrice,
      State state,
      Sale sale,
      Instant sellableFrom,
      boolean draftWaiting) {}

  public record Summary(
      String code,
      OfferKind kind,
      UUID id,
      int number,
      State state,
      Sale sale,
      String name,
      Instant sellableFrom,
      Instant sellableTo) {}

  public record Checked(OfferVersion version, List<Fault> faults, int subscribers) {}

  public static final EventTopic TOPIC = EventTopic.compacted("commerce.catalog.v1");

  private static final String SUBJECT = "offering";

  private final OfferTable table;
  private final ShelfCache shelves;
  private final TaxDisplay tax;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Outbox outbox;
  private final Clock clock;

  Catalog(
      OfferTable table,
      ShelfCache shelves,
      TaxDisplay tax,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      Clock clock) {
    this.table = table;
    this.shelves = shelves;
    this.tax = tax;
    this.transaction = transaction;
    this.audit = audit;
    this.outbox = outbox;
    this.clock = clock;
  }

  public List<Listed> page(State state, String after, int size) {
    return inTransaction(() -> table.page(state, after, size, clock.instant()));
  }

  public List<Summary> history(UUID offering) {
    List<Summary> versions = inTransaction(() -> table.history(offering, clock.instant()));
    if (versions.isEmpty()) {
      throw new OfferRefused(Reason.UNKNOWN);
    }
    return versions;
  }

  public Checked version(UUID id) {
    return inTransaction(() -> checked(table.version(id).orElseThrow(Catalog::unknown)));
  }

  public Shelf sellable(SalesChannel channel, CustomerSegment segment, int size) {
    Shelf shelf =
        size > ShelfCache.WIDTH
            ? shelf(channel, segment, null, null, size)
            : shelves.read(
                channel, segment, () -> shelf(channel, segment, null, null, ShelfCache.WIDTH));
    return shelf.upTo(size);
  }

  public Shelf sellable(
      SalesChannel channel, CustomerSegment segment, Instant at, String after, int size) {
    return shelf(channel, segment, at, after, size);
  }

  public Checked create(String code, OfferKind kind, String name) {
    OfferTerms terms = OfferTerms.named(name);
    refuse(Reason.INVALID, OfferRules.onCreating(code, terms));
    return inTransaction(
        () -> {
          UUID offering = newId();
          if (!table.insertOffering(offering, code, kind)) {
            throw new OfferRefused(Reason.CODE_TAKEN);
          }
          return drafted(offering, kind, 1, terms, "offering.create");
        });
  }

  public Checked startDraft(UUID offering) {
    return inTransaction(
        () -> {
          OfferVersion newest = table.newestVersion(offering).orElseThrow(Catalog::unknown);
          if (newest.state() == State.DRAFT) {
            throw new OfferRefused(Reason.DRAFT_EXISTS);
          }
          return drafted(
              offering,
              newest.kind(),
              newest.number() + 1,
              newest.terms().startingAt(null),
              "offering.draft");
        });
  }

  public Checked save(UUID id, long revision, OfferTerms terms) {
    return inTransaction(
        () -> {
          OfferVersion before = draft(id, revision);
          refuse(Reason.INVALID, OfferRules.onSaving(terms, tax.categories()));
          table.save(before, terms);
          OfferVersion after = table.version(id).orElseThrow(Catalog::unknown);
          audit.record(change("offering.save", after).from(values(before)).to(values(after)));
          return checked(after);
        });
  }

  public void delete(UUID id, long revision) {
    transaction.executeWithoutResult(
        status -> {
          OfferVersion draft = draft(id, revision);
          table.delete(draft);
          audit.record(change("offering.delete", draft).from(values(draft)));
        });
  }

  public Checked publish(UUID id, long revision, String publisher) {
    Checked published =
        inTransaction(
            () -> {
              OfferVersion draft = draft(id, revision);
              Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
              refuse(Reason.NOT_READY, faults(draft, now));
              Instant start = draft.terms().sellableFrom();
              table.publish(draft, start == null ? now : start, publisher, now);
              return announced("offering.published", "offering.publish", draft);
            });
    shelves.renew();
    return published;
  }

  public Checked retire(UUID id) {
    Checked retired =
        inTransaction(
            () -> {
              OfferVersion before = table.versionToChange(id).orElseThrow(Catalog::unknown);
              if (before.state() != State.PUBLISHED) {
                throw new OfferRefused(Reason.NOT_PUBLISHED);
              }
              table.retire(id, clock.instant().truncatedTo(ChronoUnit.MILLIS));
              return announced("offering.retired", "offering.retire", before);
            });
    shelves.renew();
    return retired;
  }

  private Shelf shelf(
      SalesChannel channel, CustomerSegment segment, Instant at, String after, int size) {
    return inTransaction(
        () -> table.sellable(channel, segment, at == null ? clock.instant() : at, after, size));
  }

  private Checked drafted(
      UUID offering, OfferKind kind, int number, OfferTerms terms, String action) {
    UUID id = newId();
    if (!table.insertDraft(id, offering, number, kind, terms)) {
      throw new OfferRefused(Reason.DRAFT_EXISTS);
    }
    OfferVersion draft = table.version(id).orElseThrow(Catalog::unknown);
    audit.record(change(action, draft).to(values(draft)));
    return checked(draft);
  }

  private Checked announced(String event, String action, OfferVersion before) {
    OfferVersion after = table.version(before.id()).orElseThrow(Catalog::unknown);
    audit.record(change(action, after).from(values(before)).to(values(after)));
    outbox.publish(
        TOPIC, List.of(new Message(after.id().toString(), event, 1, OfferEvent.of(after))));
    return checked(after);
  }

  private OfferVersion draft(UUID id, long revision) {
    OfferVersion version = table.versionToChange(id).orElseThrow(Catalog::unknown);
    if (version.state() != State.DRAFT) {
      throw new OfferRefused(Reason.FROZEN);
    }
    if (version.revision() != revision) {
      throw new OfferRefused(Reason.CHANGED);
    }
    return version;
  }

  private Checked checked(OfferVersion version) {
    Instant now = clock.instant();
    return version.state() == State.DRAFT
        ? new Checked(version, faults(version, now), 0)
        : new Checked(version, List.of(), table.usersOf(version.id(), now));
  }

  private List<Fault> faults(OfferVersion draft, Instant now) {
    return OfferRules.onPublishing(
        draft.code(),
        draft.kind(),
        draft.terms(),
        table.surroundings(draft, now, tax.categories()));
  }

  private static void refuse(Reason reason, List<Fault> faults) {
    if (!faults.isEmpty()) {
      throw new OfferRefused(reason, faults);
    }
  }

  private static Change change(String action, OfferVersion version) {
    return Change.of(action, SUBJECT, version.code());
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> values(OfferVersion version) {
    Map<String, Object> values = OfferTable.JSON.convertValue(version.terms(), Map.class);
    values.put("number", version.number());
    values.put("state", version.state().name());
    return values;
  }

  private <T> T inTransaction(Supplier<T> work) {
    return transaction.execute(status -> work.get());
  }

  private UUID newId() {
    return Uuid7.at(clock.instant());
  }

  private static OfferRefused unknown() {
    return new OfferRefused(Reason.UNKNOWN);
  }
}
