package dev.chargeline.charging.adapter;

import static dev.chargeline.charging.adapter.ChargingProblems.given;

import dev.chargeline.charging.adapter.generated.ChargeReversal;
import dev.chargeline.charging.adapter.generated.NewReratingJob;
import dev.chargeline.charging.adapter.generated.ReratingJob;
import dev.chargeline.charging.adapter.generated.ReratingJobPage;
import dev.chargeline.charging.adapter.generated.ReratingState;
import dev.chargeline.charging.adapter.generated.UsageApi;
import dev.chargeline.charging.adapter.generated.UsageCharge;
import dev.chargeline.charging.adapter.generated.UsageExplanation;
import dev.chargeline.charging.adapter.generated.UsagePage;
import dev.chargeline.charging.adapter.generated.UsagePart;
import dev.chargeline.charging.adapter.generated.UsageSource;
import dev.chargeline.charging.application.Corrections;
import dev.chargeline.charging.application.Reratings;
import dev.chargeline.charging.application.UsageScreen;
import dev.chargeline.charging.application.UsageScreen.Place;
import dev.chargeline.charging.application.UsageScreen.Search;
import dev.chargeline.charging.application.UsageView;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.RerateJob;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class UsageController implements UsageApi {

  private final UsageScreen screen;
  private final Corrections corrections;
  private final Reratings reratings;
  private final Cursors cursors;

  UsageController(
      UsageScreen screen, Corrections corrections, Reratings reratings, Cursors cursors) {
    this.screen = screen;
    this.corrections = corrections;
    this.reratings = reratings;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(value = Permission.USAGE_READ, partToo = true)
  public ResponseEntity<UsagePage> listUsage(
      UUID accountId, LocalDate from, LocalDate to, Integer limit, String after) {
    CapController.requireDays(from, to);
    int size = Cursors.size(limit);
    UUID customer = BalanceController.ownCustomer();
    String list = "usage " + given(accountId) + " " + from + " " + to;
    List<String> last = cursors.read(list, after, 2);
    List<UsageView> found =
        screen.page(
            new Search(accountId, customer, from, to),
            last.isEmpty()
                ? null
                : new Place(Instant.parse(last.get(0)), UUID.fromString(last.get(1))),
            size + 1);
    UsagePage page =
        new UsagePage(
            found.stream().limit(size).map(view -> charge(view, customer == null)).toList());
    if (found.size() <= size) {
      return ResponseEntity.ok(page);
    }
    Charge end = found.get(size - 1).charge();
    return ResponseEntity.ok(
        page.next(cursors.after(list, end.eventEnd().toString(), end.id().toString())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.USAGE_CORRECT)
  public ResponseEntity<UsageCharge> reverseCharge(
      UUID id, String idempotencyKey, ChargeReversal wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(charge(corrections.reverse(id, wanted.getReason()), true));
  }

  @Override
  @RequiresPermission(Permission.USAGE_READ)
  public ResponseEntity<ReratingJobPage> listReratingJobs(Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = "rerating-jobs";
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    List<RerateJob> found = reratings.page(last, size + 1);
    ReratingJobPage page =
        new ReratingJobPage(found.stream().limit(size).map(UsageController::job).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).id().toString()))
            : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.USAGE_CORRECT)
  public ResponseEntity<ReratingJob> planReratingJob(String idempotencyKey, NewReratingJob wanted) {
    CapController.requireDays(given(wanted.getFrom()), given(wanted.getTo()));
    return ResponseEntity.accepted()
        .body(
            job(
                reratings.plan(
                    new Reratings.Wish(
                        wanted.getAccountIds(),
                        wanted.getOfferingVersionId(),
                        given(wanted.getNewOfferingVersionId()),
                        wanted.getFrom(),
                        wanted.getTo(),
                        wanted.getReason(),
                        Boolean.TRUE.equals(wanted.getDryRun())),
                    person())));
  }

  @Override
  @RequiresPermission(Permission.USAGE_READ)
  public ResponseEntity<ReratingJob> readReratingJob(UUID id) {
    return ResponseEntity.ok(job(reratings.job(id)));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.USAGE_CORRECT_APPROVE)
  public ResponseEntity<ReratingJob> approveReratingJob(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(job(reratings.approve(id, person())));
  }

  private static String person() {
    return Caller.current().orElseThrow().id();
  }

  private static UsageCharge charge(UsageView view, boolean isStaff) {
    Charge charge = view.charge();
    return new UsageCharge(
            charge.id(),
            charge.accountId(),
            UsageSource.valueOf(charge.source().name()),
            charge.ratingGroup(),
            charge.eventStart(),
            charge.eventEnd(),
            charge.units().toPlainString(),
            charge.allowanceUnits().toPlainString(),
            charge.net().toPlainString(),
            charge.tax().toPlainString(),
            charge.gross().toPlainString(),
            charge.currency(),
            charge.periodStart(),
            view.late(),
            charge.ratingVersion(),
            explanation(charge.explanation(), isStaff))
        .line(view.line())
        .unit(SessionController.unitOf(charge.ratingGroup()))
        .reverses(charge.reverses())
        .reversedBy(view.reversedBy());
  }

  private static UsageExplanation explanation(Charge.Explanation told, boolean isStaff) {
    return new UsageExplanation(
            told.offer(),
            told.price().toPlainString(),
            told.taxRate().toPlainString(),
            told.parts().stream().map(UsageController::part).toList())
        .onlineUnits(told.onlineUnits())
        .recordUnits(told.recordUnits())
        .reason(isStaff ? told.reason() : null);
  }

  private static UsagePart part(Charge.Part part) {
    return new UsagePart(UsagePart.KindEnum.valueOf(part.kind().name()))
        .bucketId(part.bucketId())
        .units(plain(part.units()))
        .steps(part.steps())
        .amount(plain(part.amount()))
        .before(plain(part.before()))
        .after(plain(part.after()));
  }

  private static ReratingJob job(RerateJob job) {
    return new ReratingJob(
            job.id(),
            job.newOfferingVersionId(),
            job.from(),
            job.to(),
            job.reason(),
            job.dryRun(),
            ReratingState.valueOf(job.state().name()),
            job.requestedBy(),
            job.requestedAt(),
            job.currency(),
            job.doneCharges(),
            job.doneOldSum().toPlainString(),
            job.doneNewSum().toPlainString())
        .accountIds(job.accountIds())
        .offeringVersionId(job.offeringVersionId())
        .offer(job.offer())
        .newOffer(job.newOffer())
        .approvedBy(job.approvedBy())
        .approvedAt(job.approvedAt())
        .charges(job.charges())
        .oldSum(plain(job.oldSum()))
        .newSum(plain(job.newSum()))
        .unfundedUnits(plain(job.unfundedUnits()))
        .failure(job.failure() == null ? null : ReratingJob.FailureEnum.valueOf(job.failure()))
        .finishedAt(job.finishedAt());
  }

  private static String plain(BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }
}
