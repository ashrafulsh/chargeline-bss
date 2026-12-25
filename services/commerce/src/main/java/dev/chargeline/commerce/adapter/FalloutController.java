package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.FalloutApi;
import dev.chargeline.commerce.adapter.generated.FalloutCase;
import dev.chargeline.commerce.adapter.generated.FalloutCode;
import dev.chargeline.commerce.adapter.generated.FalloutPage;
import dev.chargeline.commerce.adapter.generated.FalloutRepair;
import dev.chargeline.commerce.adapter.generated.FalloutRetried;
import dev.chargeline.commerce.adapter.generated.FalloutRetry;
import dev.chargeline.commerce.adapter.generated.FalloutState;
import dev.chargeline.commerce.application.CaseRow;
import dev.chargeline.commerce.application.FalloutCases;
import dev.chargeline.commerce.application.FalloutCases.Bulk;
import dev.chargeline.commerce.application.FalloutCases.Wish;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Problems;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class FalloutController implements FalloutApi {

  private static final String LIST = "fallout";
  private static final int LONGEST_REASON = 500;
  private static final int LONGEST_REFERENCE = 120;
  private static final int MOST_AT_ONCE = 200;

  private final FalloutCases cases;
  private final Cursors cursors;

  FalloutController(FalloutCases cases, Cursors cursors) {
    this.cases = cases;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.ORDER_FALLOUT_RESOLVE)
  public ResponseEntity<FalloutPage> listFalloutCases(
      FalloutState state, FalloutCode code, String assignee, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = LIST + " " + state + " " + code + " " + assignee;
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    List<CaseRow> found =
        cases.page(
            state == null
                ? null
                : dev.chargeline.commerce.domain.FalloutState.valueOf(state.name()),
            code == null ? null : dev.chargeline.commerce.domain.FalloutCode.of(code.getValue()),
            assignee,
            last,
            size + 1);
    FalloutPage page =
        new FalloutPage(found.stream().limit(size).map(FalloutBodies::entry).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).id().toString()))
            : page);
  }

  @Override
  @GetMapping("/api/commerce/v1/fallout-cases/{id:[0-9a-fA-F-]+}")
  @RequiresPermission(Permission.ORDER_READ)
  public ResponseEntity<FalloutCase> readFalloutCase(UUID id) {
    return ResponseEntity.ok(FalloutBodies.one(cases.one(id)));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.ORDER_FALLOUT_RESOLVE)
  public ResponseEntity<FalloutCase> assignFalloutCase(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(FalloutBodies.one(cases.assign(id, SubscriptionController.person())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.ORDER_FALLOUT_RESOLVE)
  public ResponseEntity<FalloutCase> repairFalloutCase(
      UUID id, String idempotencyKey, FalloutRepair wanted) {
    Wish wish =
        new Wish(
            Repair.valueOf(wanted.getRepair().name()),
            text(wanted.getReason(), LONGEST_REASON, "reason-invalid", "Say why"),
            wanted.getReference() == null
                ? null
                : text(wanted.getReference(), LONGEST_REFERENCE, "reference-invalid", "Name it"),
            wanted.getMsisdnId(),
            wanted.getSimCardId());
    return ResponseEntity.ok(
        FalloutBodies.one(cases.repair(id, wish, SubscriptionController.person())));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.ORDER_FALLOUT_RESOLVE)
  public ResponseEntity<FalloutRetried> retryFalloutCases(
      String idempotencyKey, FalloutRetry wanted) {
    Set<UUID> ids = new LinkedHashSet<>(wanted.getIds());
    if (ids.isEmpty() || wanted.getIds().size() > MOST_AT_ONCE) {
      throw Problems.refusal(
          HttpStatus.UNPROCESSABLE_CONTENT, "ids-invalid", "Choose 1 to 200 cases.");
    }
    Bulk done = cases.retry(ids, SubscriptionController.person());
    return ResponseEntity.ok(new FalloutRetried(done.again(), done.left()));
  }

  private static String text(String given, int longest, String code, String what) {
    String text = given.strip();
    if (text.isEmpty() || text.length() > longest) {
      throw Problems.refusal(
          HttpStatus.UNPROCESSABLE_CONTENT, code, what + " in 1 to " + longest + " characters.");
    }
    return text;
  }
}
