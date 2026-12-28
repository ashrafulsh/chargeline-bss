package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.adapter.generated.Reprocess;
import dev.chargeline.mediation.adapter.generated.ReprocessResult;
import dev.chargeline.mediation.adapter.generated.SuspenseApi;
import dev.chargeline.mediation.adapter.generated.SuspenseDetail;
import dev.chargeline.mediation.adapter.generated.SuspenseFix;
import dev.chargeline.mediation.adapter.generated.SuspenseGroup;
import dev.chargeline.mediation.adapter.generated.SuspenseItem;
import dev.chargeline.mediation.adapter.generated.SuspensePage;
import dev.chargeline.mediation.adapter.generated.SuspenseReason;
import dev.chargeline.mediation.adapter.generated.SuspenseSummary;
import dev.chargeline.mediation.application.Choice;
import dev.chargeline.mediation.application.Fix;
import dev.chargeline.mediation.application.Suspense;
import dev.chargeline.mediation.application.Suspense.Detail;
import dev.chargeline.mediation.application.Suspense.Item;
import dev.chargeline.mediation.application.Suspense.Repaired;
import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class SuspenseController implements SuspenseApi {

  private final Suspense suspense;
  private final Cursors cursors;

  SuspenseController(Suspense suspense, Cursors cursors) {
    this.suspense = suspense;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<SuspensePage> listSuspense(
      SuspenseReason reason, Integer limit, String after) {
    int size = Cursors.size(limit);
    String name = "suspense " + reason;
    List<String> last = cursors.read(name, after, 1);
    List<Item> found =
        suspense.page(
            suspicion(reason), last.isEmpty() ? null : UUID.fromString(last.getFirst()), size + 1);
    SuspensePage page =
        new SuspensePage(found.stream().limit(size).map(SuspenseController::item).toList());
    if (found.size() > size) {
      page.next(cursors.after(name, found.get(size - 1).id().toString()));
    }
    return ResponseEntity.ok(page);
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<SuspenseSummary> readSuspenseSummary() {
    return ResponseEntity.ok(
        new SuspenseSummary(
            suspense.groups().stream()
                .map(
                    group ->
                        new SuspenseGroup(
                            SuspenseReason.valueOf(group.reason().name()),
                            group.records(),
                            group.oldest()))
                .toList()));
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<Resource> exportSuspense(SuspenseReason reason) {
    return ResponseEntity.ok()
        .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"suspense.csv\"")
        .body(
            new ByteArrayResource(
                suspense.export(suspicion(reason)).getBytes(StandardCharsets.UTF_8)));
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<SuspenseDetail> readSuspenseRecord(UUID id) {
    Detail detail = suspense.read(id);
    return ResponseEntity.ok(
        new SuspenseDetail(item(detail.item()), FileController.values(detail.raw()))
            .fix(
                new SuspenseFix()
                    .identifierKind(
                        detail.fix().identifierKind() == null
                            ? null
                            : SuspenseFix.IdentifierKindEnum.valueOf(detail.fix().identifierKind()))
                    .identifier(detail.fix().identifier())
                    .ratingGroup(detail.fix().ratingGroup())));
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<ReprocessResult> reprocessSuspense(Reprocess wanted) {
    SuspenseFix fix = wanted.getFix() == null ? new SuspenseFix() : wanted.getFix();
    Repaired repaired =
        suspense.reprocess(
            choice(wanted.getIds(), wanted.getReason()),
            new Fix(
                fix.getIdentifierKind() == null ? null : fix.getIdentifierKind().name(),
                fix.getIdentifier(),
                fix.getRatingGroup()));
    return ResponseEntity.ok(
        new ReprocessResult(repaired.accepted(), repaired.duplicate(), repaired.suspended()));
  }

  static Choice choice(List<UUID> ids, SuspenseReason reason) {
    if (ids != null) {
      ids.forEach(MediationProblems::given);
    }
    return new Choice(ids, suspicion(reason));
  }

  private static Suspicion suspicion(SuspenseReason reason) {
    return reason == null ? null : Suspicion.valueOf(reason.name());
  }

  private static SuspenseItem item(Item item) {
    return new SuspenseItem(
            item.id(),
            item.source(),
            SuspenseReason.valueOf(item.reason().name()),
            item.recordId(),
            item.ratingGroup(),
            item.start(),
            item.units(),
            SuspenseItem.StateEnum.valueOf(item.state()),
            item.attempts(),
            item.receivedAt())
        .fileId(item.fileId())
        .fileName(item.fileName())
        .nextTryAt(item.nextTryAt());
  }
}
