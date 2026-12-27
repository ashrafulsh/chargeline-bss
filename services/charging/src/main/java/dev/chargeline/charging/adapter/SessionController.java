package dev.chargeline.charging.adapter;

import static dev.chargeline.charging.adapter.ChargingProblems.given;

import dev.chargeline.charging.adapter.generated.BucketUnit;
import dev.chargeline.charging.adapter.generated.Session;
import dev.chargeline.charging.adapter.generated.SessionAnomaly;
import dev.chargeline.charging.adapter.generated.SessionCall;
import dev.chargeline.charging.adapter.generated.SessionDetail;
import dev.chargeline.charging.adapter.generated.SessionGrant;
import dev.chargeline.charging.adapter.generated.SessionNotice;
import dev.chargeline.charging.adapter.generated.SessionPage;
import dev.chargeline.charging.adapter.generated.SessionState;
import dev.chargeline.charging.adapter.generated.SessionUsage;
import dev.chargeline.charging.adapter.generated.SessionsApi;
import dev.chargeline.charging.application.SessionScreen;
import dev.chargeline.charging.application.SessionScreen.Place;
import dev.chargeline.charging.application.SessionView;
import dev.chargeline.charging.domain.SessionScene.State;
import dev.chargeline.charging.domain.Verdict.GroupResult;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.rating.RatingGroup;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class SessionController implements SessionsApi {

  private final SessionScreen screen;
  private final Cursors cursors;

  SessionController(SessionScreen screen, Cursors cursors) {
    this.screen = screen;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(value = Permission.USAGE_READ, partToo = true)
  public ResponseEntity<SessionPage> listSessions(
      UUID accountId, SessionState state, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = "sessions " + given(accountId) + " " + state;
    List<String> last = cursors.read(list, after, 2);
    List<SessionView> found =
        screen.sessions(
            accountId,
            BalanceController.ownCustomer(),
            state == null ? null : State.valueOf(state.name()),
            last.isEmpty()
                ? null
                : new Place(Instant.parse(last.get(0)), UUID.fromString(last.get(1))),
            size + 1);
    SessionPage page =
        new SessionPage(found.stream().limit(size).map(SessionController::session).toList());
    if (found.size() <= size) {
      return ResponseEntity.ok(page);
    }
    SessionView end = found.get(size - 1);
    return ResponseEntity.ok(
        page.next(cursors.after(list, end.openedAt().toString(), end.id().toString())));
  }

  @Override
  @RequiresPermission(value = Permission.USAGE_READ, partToo = true)
  public ResponseEntity<SessionDetail> readSession(UUID id) {
    SessionView.Detail found = screen.session(id, BalanceController.ownCustomer());
    return ResponseEntity.ok(
        new SessionDetail(
            session(found.session()),
            found.calls().stream().map(SessionController::call).toList(),
            found.notices().stream().map(SessionController::notice).toList()));
  }

  private static Session session(SessionView view) {
    return new Session(
            view.id(),
            view.accountId(),
            view.subscriptionId(),
            view.currency(),
            SessionState.valueOf(view.state().name()),
            view.openedAt(),
            view.lastRequestAt(),
            view.anomalies().stream().map(kind -> SessionAnomaly.valueOf(kind.name())).toList(),
            view.usage().stream()
                .map(
                    one ->
                        new SessionUsage(one.ratingGroup(), one.used(), one.cost().toPlainString())
                            .unit(unitOf(one.ratingGroup())))
                .toList())
        .line(view.line())
        .chargingId(view.chargingId())
        .closedAt(view.closedAt())
        .expiresAt(view.expiresAt())
        .abortReason(
            view.abortReason() == null
                ? null
                : Session.AbortReasonEnum.valueOf(view.abortReason()));
  }

  private static SessionNotice notice(SessionView.Told told) {
    return new SessionNotice(
            SessionNotice.KindEnum.valueOf(told.reason().kind().name()),
            SessionNotice.ReasonEnum.valueOf(told.reason().name()),
            SessionNotice.StateEnum.valueOf(told.state()),
            told.askedAt(),
            told.tries())
        .lastTryAt(told.lastTryAt())
        .lastStatus(told.lastStatus());
  }

  private static SessionCall call(SessionView.Call call) {
    return new SessionCall(
        call.sequence(),
        SessionCall.KindEnum.valueOf(call.kind().name()),
        call.at(),
        call.status(),
        call.verdict() == null
            ? List.of()
            : call.verdict().groups().stream().map(SessionController::grant).toList());
  }

  private static SessionGrant grant(GroupResult result) {
    boolean hasQuota = result.quota() != null;
    return new SessionGrant(
            result.ratingGroup(),
            SessionGrant.ResultEnum.valueOf(result.code().name()),
            hasQuota && result.quota().last())
        .unit(unitOf(result.ratingGroup()))
        .granted(hasQuota ? result.quota().units() : null);
  }

  private static BucketUnit unitOf(int ratingGroup) {
    return Arrays.stream(RatingGroup.values())
        .filter(group -> group.code() == ratingGroup)
        .findFirst()
        .map(
            group ->
                switch (group.unit()) {
                  case BYTES -> BucketUnit.BYTE;
                  case SECONDS -> BucketUnit.SECOND;
                  case ITEMS -> BucketUnit.MESSAGE;
                })
        .orElse(null);
  }
}
