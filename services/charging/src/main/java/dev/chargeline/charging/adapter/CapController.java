package dev.chargeline.charging.adapter;

import static dev.chargeline.charging.adapter.ChargingProblems.given;

import dev.chargeline.charging.adapter.generated.BucketUnit;
import dev.chargeline.charging.adapter.generated.Cap;
import dev.chargeline.charging.adapter.generated.CapLift;
import dev.chargeline.charging.adapter.generated.CapPrice;
import dev.chargeline.charging.adapter.generated.Caps;
import dev.chargeline.charging.adapter.generated.CapsApi;
import dev.chargeline.charging.adapter.generated.UnfundedEntry;
import dev.chargeline.charging.adapter.generated.UnfundedPage;
import dev.chargeline.charging.adapter.generated.UnfundedReason;
import dev.chargeline.charging.application.CapView;
import dev.chargeline.charging.application.Caps.Channel;
import dev.chargeline.charging.application.Caps.Consent;
import dev.chargeline.charging.application.UnfundedUsage;
import dev.chargeline.charging.application.UnfundedUsage.Entry;
import dev.chargeline.charging.application.UnfundedUsage.Place;
import dev.chargeline.charging.application.UnfundedUsage.Search;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Problems;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class CapController implements CapsApi {

  private final dev.chargeline.charging.application.Caps caps;
  private final UnfundedUsage unfunded;
  private final Cursors cursors;

  CapController(
      dev.chargeline.charging.application.Caps caps, UnfundedUsage unfunded, Cursors cursors) {
    this.caps = caps;
    this.unfunded = unfunded;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(value = Permission.BALANCE_READ, partToo = true)
  public ResponseEntity<Caps> readCaps(UUID id) {
    return ResponseEntity.ok(shown(caps.caps(id, BalanceController.ownCustomer())));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.CAP_LIFT, partToo = true)
  public ResponseEntity<Caps> liftCap(UUID id, String code, String idempotencyKey, CapLift wanted) {
    UUID customer = BalanceController.ownCustomer();
    return ResponseEntity.ok(
        shown(
            caps.lift(
                id,
                customer,
                code,
                new Consent(
                    Caller.current().orElseThrow().id(),
                    customer == null ? Channel.STAFF : Channel.SELF_CARE,
                    given(wanted.getTextVersion())))));
  }

  @Override
  @RequiresPermission(Permission.USAGE_UNFUNDED_READ)
  public ResponseEntity<UnfundedPage> listUnfundedUsage(
      LocalDate from, LocalDate to, UnfundedReason reason, Integer limit, String after) {
    requireDays(from, to);
    int size = Cursors.size(limit);
    String list = "unfunded " + from + " " + to + " " + reason;
    List<String> last = cursors.read(list, after, 2);
    List<Entry> found =
        unfunded.page(
            new Search(from, to, reason == null ? null : Unpaid.valueOf(reason.name())),
            last.isEmpty()
                ? null
                : new Place(Instant.parse(last.get(0)), UUID.fromString(last.get(1))),
            size + 1);
    UnfundedPage page =
        new UnfundedPage(found.stream().limit(size).map(CapController::entry).toList());
    if (found.size() <= size) {
      return ResponseEntity.ok(page);
    }
    Entry end = found.get(size - 1);
    return ResponseEntity.ok(
        page.next(cursors.after(list, end.at().toString(), end.id().toString())));
  }

  static void requireDays(LocalDate from, LocalDate to) {
    requireYear(from);
    requireYear(to);
    if (from != null && to != null && from.isAfter(to)) {
      throw invalid("The first day is after the last day.");
    }
  }

  private static void requireYear(LocalDate day) {
    if (day != null && (day.getYear() < 1 || day.getYear() > 9998)) {
      throw invalid("A day has a year from 1 to 9998.");
    }
  }

  private static ErrorResponseException invalid(String detail) {
    return Problems.refusal(HttpStatus.BAD_REQUEST, "filter-invalid", detail);
  }

  private static Caps shown(CapView view) {
    return new Caps(
        view.accountId(), view.currency(), view.caps().stream().map(CapController::cap).toList());
  }

  private static Cap cap(CapView.Cap cap) {
    Bucket bucket = cap.bucket();
    return new Cap(
            bucket.capCode(),
            bucket.ratingGroups(),
            bucket.granted().toPlainString(),
            bucket.used().toPlainString(),
            bucket.reserved().toPlainString(),
            bucket.extraNoticeAmount().toPlainString(),
            bucket.validFrom(),
            bucket.validTo(),
            cap.prices().stream()
                .map(
                    price ->
                        new CapPrice(
                            price.ratingGroup(),
                            BucketUnit.valueOf(price.unit().name()),
                            price.stepUnits(),
                            price.net().toPlainString(),
                            price.gross().toPlainString()))
                .toList())
        .liftedAt(bucket.liftedAt());
  }

  private static UnfundedEntry entry(Entry entry) {
    return new UnfundedEntry(
            entry.id(),
            entry.at(),
            UnfundedReason.valueOf(entry.reason().name()),
            entry.ratingGroup(),
            entry.units().toPlainString(),
            entry.currency())
        .unit(SessionController.unitOf(entry.ratingGroup()))
        .listValue(entry.listValue() == null ? null : entry.listValue().toPlainString())
        .accountId(entry.accountId())
        .customerId(entry.customerId());
  }
}
