package dev.chargeline.charging.adapter;

import static dev.chargeline.charging.adapter.ChargingProblems.given;

import dev.chargeline.charging.adapter.generated.BalanceChange;
import dev.chargeline.charging.adapter.generated.BalanceChangePage;
import dev.chargeline.charging.adapter.generated.BalanceChangeReason;
import dev.chargeline.charging.adapter.generated.BalanceChangeState;
import dev.chargeline.charging.adapter.generated.BalanceEntry;
import dev.chargeline.charging.adapter.generated.BalanceEntryPage;
import dev.chargeline.charging.adapter.generated.Balances;
import dev.chargeline.charging.adapter.generated.BalancesApi;
import dev.chargeline.charging.adapter.generated.Bucket;
import dev.chargeline.charging.adapter.generated.BucketKind;
import dev.chargeline.charging.adapter.generated.BucketUnit;
import dev.chargeline.charging.adapter.generated.NewBalanceChange;
import dev.chargeline.charging.application.BalanceChanges;
import dev.chargeline.charging.application.BalanceScreen;
import dev.chargeline.charging.application.BalanceView;
import dev.chargeline.charging.domain.BalanceChange.State;
import dev.chargeline.charging.domain.BalanceChange.Why;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class BalanceController implements BalancesApi {

  private static final String PARTNER_ROLE = "partner-api";
  private static final String CUSTOMER_ROLE = "customer";

  private final BalanceScreen screen;
  private final BalanceChanges changes;
  private final Cursors cursors;

  BalanceController(BalanceScreen screen, BalanceChanges changes, Cursors cursors) {
    this.screen = screen;
    this.changes = changes;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(value = Permission.BALANCE_READ, partToo = true)
  public ResponseEntity<Balances> readBalances(UUID id) {
    BalanceView view = screen.balances(id, ownCustomer());
    return ResponseEntity.ok(
        new Balances(
            view.accountId(),
            Balances.KindEnum.fromValue(view.kind().name()),
            view.currency(),
            view.periodStart(),
            view.periodEnd(),
            view.buckets().stream().map(BalanceController::bucket).toList()));
  }

  @Override
  @RequiresPermission(value = Permission.BALANCE_READ, partToo = true)
  public ResponseEntity<BalanceEntryPage> listBalanceEntries(UUID id, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = "balance-entries " + id;
    Long before = cursors.read(list, after, 1).stream().findFirst().map(Long::valueOf).orElse(null);
    List<BalanceView.Entry> found = screen.entries(id, ownCustomer(), before, size + 1);
    BalanceEntryPage page =
        new BalanceEntryPage(found.stream().limit(size).map(BalanceController::entry).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, String.valueOf(found.get(size - 1).id())))
            : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.BALANCE_ADJUST_REQUEST)
  public ResponseEntity<BalanceChange> requestBalanceChange(
      UUID id, String idempotencyKey, NewBalanceChange wanted) {
    return ResponseEntity.accepted()
        .body(
            change(
                changes.request(
                    new BalanceChanges.Wish(
                        id,
                        given(wanted.getBucketId()),
                        given(wanted.getAmount()),
                        Why.valueOf(given(wanted.getReasonCode()).name()),
                        wanted.getNote()),
                    person())));
  }

  @Override
  @RequiresPermission(Permission.BALANCE_ADJUST_APPROVE)
  public ResponseEntity<BalanceChangePage> listBalanceChanges(
      BalanceChangeState state, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = "balance-changes " + state;
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    var found = changes.page(state == null ? null : State.valueOf(state.name()), last, size + 1);
    BalanceChangePage page =
        new BalanceChangePage(found.stream().limit(size).map(BalanceController::change).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).id().toString()))
            : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.BALANCE_ADJUST_APPROVE)
  public ResponseEntity<BalanceChange> approveBalanceChange(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(change(changes.approve(id, person())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.BALANCE_ADJUST_APPROVE)
  public ResponseEntity<BalanceChange> rejectBalanceChange(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(change(changes.reject(id, person())));
  }

  private static String person() {
    return Caller.current().orElseThrow().id();
  }

  private static UUID ownCustomer() {
    Caller caller = Caller.current().orElseThrow();
    if (PARTNER_ROLE.equals(caller.role())) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN, "access.denied", "Partners ask through the partner interface.");
    }
    return CUSTOMER_ROLE.equals(caller.role()) ? UUID.fromString(caller.customer()) : null;
  }

  private static Bucket bucket(BalanceView.Share bucket) {
    return new Bucket(
            bucket.id(),
            BucketKind.fromValue(bucket.kind().name()),
            BucketUnit.fromValue(bucket.unit().name()),
            bucket.granted().toPlainString(),
            bucket.used().toPlainString(),
            bucket.reserved().toPlainString(),
            bucket.free().toPlainString(),
            bucket.validFrom(),
            bucket.validTo())
        .subscriptionId(bucket.subscriptionId())
        .line(bucket.line())
        .offer(bucket.offer())
        .ratingGroups(bucket.ratingGroups());
  }

  private static BalanceEntry entry(BalanceView.Entry entry) {
    return new BalanceEntry(
        entry.id(),
        entry.at(),
        entry.bucketId(),
        BucketKind.fromValue(entry.bucketKind().name()),
        BucketUnit.fromValue(entry.unit().name()),
        BalanceEntry.KindEnum.fromValue(entry.kind().name()),
        entry.granted().toPlainString(),
        entry.used().toPlainString(),
        entry.reserved().toPlainString(),
        BalanceEntry.RefTypeEnum.fromValue(entry.refType().name()),
        entry.refId());
  }

  private static BalanceChange change(dev.chargeline.charging.domain.BalanceChange change) {
    return new BalanceChange(
            change.id(),
            change.accountId(),
            change.customerId(),
            change.bucketId(),
            BucketKind.fromValue(change.bucketKind().name()),
            BucketUnit.fromValue(change.unit().name()),
            change.currency(),
            change.amount().toPlainString(),
            BalanceChangeReason.fromValue(change.reasonCode().name()),
            change.note(),
            BalanceChangeState.fromValue(change.state().name()),
            change.requestedBy(),
            change.requestedAt())
        .line(change.line())
        .offer(change.offer())
        .decidedBy(change.decidedBy())
        .decidedAt(change.decidedAt());
  }
}
