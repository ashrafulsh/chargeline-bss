package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.CatalogApi;
import dev.chargeline.commerce.adapter.generated.CustomerSegment;
import dev.chargeline.commerce.adapter.generated.NewOffering;
import dev.chargeline.commerce.adapter.generated.OfferingHistory;
import dev.chargeline.commerce.adapter.generated.OfferingPage;
import dev.chargeline.commerce.adapter.generated.OfferingTerms;
import dev.chargeline.commerce.adapter.generated.OfferingVersion;
import dev.chargeline.commerce.adapter.generated.SalesChannel;
import dev.chargeline.commerce.adapter.generated.SellablePage;
import dev.chargeline.commerce.adapter.generated.TaxCategory;
import dev.chargeline.commerce.adapter.generated.VersionState;
import dev.chargeline.commerce.application.Catalog;
import dev.chargeline.commerce.application.Shelf;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.OfferKind;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Problems;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class CatalogController implements CatalogApi {

  private static final String LIST = "offerings";
  private static final String SELLABLE = "sellable-offerings";
  private static final Instant FIRST_MOMENT = Instant.parse("2000-01-01T00:00:00Z");
  private static final Instant LAST_MOMENT = Instant.parse("9999-12-31T00:00:00Z");

  private record Counter(SalesChannel channel, CustomerSegment segment, Instant at) {}

  private final Catalog catalog;
  private final OfferBodies bodies;
  private final Cursors cursors;
  private final Clock clock;

  CatalogController(Catalog catalog, OfferBodies bodies, Cursors cursors, Clock clock) {
    this.catalog = catalog;
    this.bodies = bodies;
    this.cursors = cursors;
    this.clock = clock;
  }

  @Override
  @RequiresPermission(Permission.CATALOG_READ)
  public ResponseEntity<OfferingPage> listOfferings(
      VersionState state, Integer limit, String after) {
    int size = Cursors.size(limit);
    String last = position(LIST, after);
    List<Catalog.Listed> offers =
        catalog.page(
            state == null ? null : OfferVersion.State.valueOf(state.name()), last, size + 1);
    OfferingPage page = new OfferingPage(offers.stream().limit(size).map(bodies::listed).toList());
    return ResponseEntity.ok(
        offers.size() > size ? page.next(cursors.after(LIST, offers.get(size - 1).code())) : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.CATALOG_WRITE)
  public ResponseEntity<OfferingVersion> createOffering(String idempotencyKey, NewOffering offer) {
    return created(
        catalog.create(
            offer.getCode(), OfferKind.valueOf(offer.getKind().name()), offer.getName()));
  }

  @Override
  @RequiresPermission(Permission.CATALOG_READ)
  public ResponseEntity<OfferingHistory> readOffering(UUID id) {
    return ResponseEntity.ok(bodies.history(id, catalog.history(id)));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.CATALOG_WRITE)
  public ResponseEntity<OfferingVersion> createOfferingVersion(UUID id, String idempotencyKey) {
    return created(catalog.startDraft(id));
  }

  @Override
  @RequiresPermission(Permission.CATALOG_READ)
  public ResponseEntity<OfferingVersion> readOfferingVersion(UUID id) {
    return version(catalog.version(id));
  }

  @Override
  @RequiresPermission(Permission.CATALOG_WRITE)
  public ResponseEntity<OfferingVersion> saveOfferingVersion(
      UUID id, OfferingTerms terms, String ifMatch) {
    long revision = EntityTags.version(ifMatch);
    return version(catalog.save(id, revision, TermsReader.read(terms)));
  }

  @Override
  @RequiresPermission(Permission.CATALOG_WRITE)
  public ResponseEntity<Void> deleteOfferingVersion(UUID id, String ifMatch) {
    catalog.delete(id, EntityTags.version(ifMatch));
    return ResponseEntity.noContent().build();
  }

  @Override
  @RequiresPermission(Permission.CATALOG_PUBLISH)
  public ResponseEntity<OfferingVersion> publishOfferingVersion(UUID id, String ifMatch) {
    return frozen(
        catalog.publish(
            id, EntityTags.version(ifMatch), Caller.current().map(Caller::id).orElseThrow()));
  }

  @Override
  @RequiresPermission(Permission.CATALOG_PUBLISH)
  public ResponseEntity<OfferingVersion> retireOfferingVersion(UUID id) {
    return frozen(catalog.retire(id));
  }

  @Override
  @RequiresPermission(value = Permission.CATALOG_READ, partToo = true)
  public ResponseEntity<SellablePage> listSellableOfferings(
      SalesChannel channel, CustomerSegment segment, Instant at, Integer limit, String after) {
    int size = Cursors.size(limit);
    String last = position(SELLABLE, after);
    if (at != null && (at.isBefore(FIRST_MOMENT) || at.isAfter(LAST_MOMENT))) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "moment-invalid", "Ask for a moment from the year 2000 on.");
    }
    Counter counter = counter(channel, segment, at);
    var soldIn = dev.chargeline.commerce.domain.SalesChannel.valueOf(counter.channel().name());
    var soldTo = dev.chargeline.commerce.domain.CustomerSegment.valueOf(counter.segment().name());
    Shelf shelf =
        counter.at() == null && last == null
            ? catalog.sellable(soldIn, soldTo, size + 1)
            : catalog.sellable(soldIn, soldTo, counter.at(), last, size + 1);
    List<OfferVersion> offers = shelf.offers();
    SellablePage page =
        new SellablePage(
            shelf.currency(), offers.stream().limit(size).map(bodies::sellable).toList());
    return ResponseEntity.ok(
        offers.size() > size
            ? page.next(cursors.after(SELLABLE, offers.get(size - 1).code()))
            : page);
  }

  @Override
  @RequiresPermission(Permission.CATALOG_READ)
  public ResponseEntity<List<TaxCategory>> listTaxCategories() {
    return ResponseEntity.ok(bodies.taxCategories());
  }

  private static Counter counter(SalesChannel channel, CustomerSegment segment, Instant at) {
    return switch (Caller.current().map(Caller::role).orElseThrow()) {
      case "customer" -> new Counter(SalesChannel.SELF_CARE, CustomerSegment.CONSUMER, null);
      case "partner-api" ->
          new Counter(
              SalesChannel.PARTNER, segment == null ? CustomerSegment.CONSUMER : segment, null);
      default ->
          new Counter(
              channel == null ? SalesChannel.STAFF : channel,
              segment == null ? CustomerSegment.CONSUMER : segment,
              at);
    };
  }

  private String position(String list, String after) {
    return cursors.read(list, after, 1).stream().findFirst().orElse(null);
  }

  private ResponseEntity<OfferingVersion> created(Catalog.Checked draft) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .eTag(EntityTags.of(draft.version().revision()))
        .body(bodies.version(draft.version(), draft.faults(), clock.instant()));
  }

  private ResponseEntity<OfferingVersion> version(Catalog.Checked checked) {
    return answer(checked.version(), checked.faults());
  }

  private ResponseEntity<OfferingVersion> frozen(OfferVersion version) {
    return answer(version, List.of());
  }

  private ResponseEntity<OfferingVersion> answer(OfferVersion version, List<Fault> faults) {
    return ResponseEntity.ok()
        .eTag(EntityTags.of(version.revision()))
        .body(bodies.version(version, faults, clock.instant()));
  }
}
