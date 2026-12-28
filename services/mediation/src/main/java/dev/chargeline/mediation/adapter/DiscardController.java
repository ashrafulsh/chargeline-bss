package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.adapter.generated.DiscardCount;
import dev.chargeline.mediation.adapter.generated.DiscardPage;
import dev.chargeline.mediation.adapter.generated.DiscardRequest;
import dev.chargeline.mediation.adapter.generated.DiscardState;
import dev.chargeline.mediation.adapter.generated.DiscardsApi;
import dev.chargeline.mediation.adapter.generated.NewDiscard;
import dev.chargeline.mediation.application.Discards;
import dev.chargeline.mediation.application.Discards.Request;
import dev.chargeline.mediation.application.Discards.State;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class DiscardController implements DiscardsApi {

  private final Discards discards;
  private final Cursors cursors;

  DiscardController(Discards discards, Cursors cursors) {
    this.discards = discards;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_DISCARD_APPROVE)
  public ResponseEntity<DiscardPage> listDiscardRequests(
      DiscardState state, Integer limit, String after) {
    int size = Cursors.size(limit);
    String name = "discards " + state;
    List<String> last = cursors.read(name, after, 1);
    List<Request> found =
        discards.page(
            state == null ? null : State.valueOf(state.name()),
            last.isEmpty() ? null : UUID.fromString(last.getFirst()),
            size + 1);
    DiscardPage page =
        new DiscardPage(found.stream().limit(size).map(DiscardController::shown).toList());
    if (found.size() > size) {
      page.next(cursors.after(name, found.get(size - 1).id().toString()));
    }
    return ResponseEntity.ok(page);
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<DiscardRequest> requestDiscard(NewDiscard wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                discards.ask(
                    SuspenseController.choice(wanted.getIds(), wanted.getReason()),
                    wanted.getNote(),
                    person())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.MEDIATION_DISCARD_APPROVE)
  public ResponseEntity<DiscardRequest> approveDiscard(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(shown(discards.decide(id, true, person())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.MEDIATION_DISCARD_APPROVE)
  public ResponseEntity<DiscardRequest> rejectDiscard(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(shown(discards.decide(id, false, person())));
  }

  private static String person() {
    return Caller.current().orElseThrow().id();
  }

  private static DiscardRequest shown(Request request) {
    return new DiscardRequest(
            request.id(),
            request.note(),
            request.records(),
            request.units().toPlainString(),
            counts(request.contents().reasons()),
            counts(request.contents().sources()),
            request.contents().from(),
            request.contents().to(),
            DiscardState.valueOf(request.state().name()),
            request.requestedBy(),
            request.requestedAt())
        .decidedBy(request.decidedBy())
        .decidedAt(request.decidedAt());
  }

  private static List<DiscardCount> counts(Map<String, Long> records) {
    return records.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(entry -> new DiscardCount(entry.getKey(), entry.getValue()))
        .toList();
  }
}
