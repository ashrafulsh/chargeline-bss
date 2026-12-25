package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.NewAddOn;
import dev.chargeline.commerce.adapter.generated.PlanChange;
import dev.chargeline.commerce.adapter.generated.Subscription;
import dev.chargeline.commerce.adapter.generated.SubscriptionPage;
import dev.chargeline.commerce.adapter.generated.SubscriptionsApi;
import dev.chargeline.commerce.adapter.generated.SuspensionWish;
import dev.chargeline.commerce.adapter.generated.Termination;
import dev.chargeline.commerce.application.LineChanges;
import dev.chargeline.commerce.application.LineRow;
import dev.chargeline.commerce.application.LineView;
import dev.chargeline.commerce.application.Subscriptions;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.SuspensionReason;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Permissions;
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
class SubscriptionController implements SubscriptionsApi {

  private static final String LIST = "lines";
  private static final String CUSTOMER_ROLE = "customer";
  private static final String PARTNER_ROLE = "partner-api";

  private final Subscriptions lines;
  private final LineChanges changes;
  private final Permissions permissions;
  private final Cursors cursors;
  private final Clock clock;

  SubscriptionController(
      Subscriptions lines,
      LineChanges changes,
      Permissions permissions,
      Cursors cursors,
      Clock clock) {
    this.lines = lines;
    this.changes = changes;
    this.permissions = permissions;
    this.cursors = cursors;
    this.clock = clock;
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_READ, partToo = true)
  public ResponseEntity<SubscriptionPage> listSubscriptions(
      UUID accountId, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = LIST + " " + accountId;
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    Instant now = clock.instant();
    List<LineRow> found = lines.page(accountId, person(), last, size + 1);
    SubscriptionPage page =
        new SubscriptionPage(
            found.stream().limit(size).map(row -> LineBodies.entry(row, now)).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).line().id().toString()))
            : page);
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_READ, partToo = true)
  public ResponseEntity<Subscription> readSubscription(UUID id) {
    return answer(HttpStatus.OK, lines.line(id, person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.SUBSCRIPTION_CHANGE, partToo = true)
  public ResponseEntity<Subscription> changePlan(
      UUID id, String idempotencyKey, PlanChange change, String ifMatch) {
    return onItsWay(
        changes.changePlan(
            id,
            EntityTags.version(ifMatch),
            change.getOfferingVersionId(),
            OrderItem.Start.valueOf(change.getWhen().name()),
            person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.SUBSCRIPTION_CHANGE, partToo = true)
  public ResponseEntity<Subscription> addAddOn(
      UUID id, String idempotencyKey, NewAddOn wanted, String ifMatch) {
    return onItsWay(
        changes.addOn(id, EntityTags.version(ifMatch), wanted.getOfferingVersionId(), person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.SUBSCRIPTION_CHANGE, partToo = true)
  public ResponseEntity<Subscription> suspendSubscription(
      UUID id, String idempotencyKey, SuspensionWish wish, String ifMatch) {
    SuspensionReason reason = reason(wish);
    return onItsWay(lines.suspend(id, EntityTags.version(ifMatch), reason, person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.SUBSCRIPTION_CHANGE, partToo = true)
  public ResponseEntity<Subscription> resumeSubscription(
      UUID id, String idempotencyKey, SuspensionWish wish, String ifMatch) {
    SuspensionReason reason = reason(wish);
    return onItsWay(lines.resume(id, EntityTags.version(ifMatch), reason, person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.SUBSCRIPTION_CHANGE)
  public ResponseEntity<Subscription> terminateSubscription(
      UUID id, String idempotencyKey, Termination end, String ifMatch) {
    return onItsWay(changes.terminate(id, EntityTags.version(ifMatch), end.getOn(), person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.SUBSCRIPTION_CHANGE)
  public ResponseEntity<Subscription> withdrawTermination(
      UUID id, String idempotencyKey, String ifMatch) {
    return onItsWay(changes.withdraw(id, EntityTags.version(ifMatch), person()));
  }

  private SuspensionReason reason(SuspensionWish wish) {
    SuspensionReason reason = SuspensionReason.valueOf(wish.getReason().name());
    if (reason == SuspensionReason.DUNNING) {
      throw new LineRefused(LineRefused.Reason.REASON_NOT_YOURS);
    }
    if (reason == SuspensionReason.FRAUD) {
      permissions.require(Permission.SUBSCRIPTION_FRAUD_SUSPEND);
    }
    return reason;
  }

  static Person person() {
    Caller caller = Caller.current().orElseThrow();
    if (PARTNER_ROLE.equals(caller.role())) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN, "access.denied", "Partners order through the partner interface.");
    }
    return new Person(caller.id(), isCustomer(caller) ? UUID.fromString(caller.customer()) : null);
  }

  private static boolean isCustomer(Caller caller) {
    return CUSTOMER_ROLE.equals(caller.role());
  }

  private ResponseEntity<Subscription> onItsWay(LineView line) {
    return answer(HttpStatus.ACCEPTED, line);
  }

  private ResponseEntity<Subscription> answer(HttpStatus status, LineView view) {
    boolean staff = !isCustomer(Caller.current().orElseThrow());
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(view.line().version()))
        .body(LineBodies.line(view, staff, clock.instant()));
  }
}
