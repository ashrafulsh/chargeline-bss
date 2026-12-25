package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.NewOrder;
import dev.chargeline.commerce.adapter.generated.Order;
import dev.chargeline.commerce.adapter.generated.OrderItems;
import dev.chargeline.commerce.adapter.generated.OrderPage;
import dev.chargeline.commerce.adapter.generated.OrderRelease;
import dev.chargeline.commerce.adapter.generated.OrderState;
import dev.chargeline.commerce.adapter.generated.OrdersApi;
import dev.chargeline.commerce.application.OrderRow.Entry;
import dev.chargeline.commerce.application.OrderView;
import dev.chargeline.commerce.application.Orders;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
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
class OrderController implements OrdersApi {

  private static final String LIST = "orders";
  private static final int MOST_ITEMS = 50;
  private static final int LONGEST_REASON = 500;

  private final Orders orders;
  private final Cursors cursors;
  private final Clock clock;

  OrderController(Orders orders, Cursors cursors, Clock clock) {
    this.orders = orders;
    this.cursors = cursors;
    this.clock = clock;
  }

  @Override
  @RequiresPermission(value = Permission.ORDER_READ, partToo = true)
  public ResponseEntity<OrderPage> listOrders(
      OrderState state, UUID accountId, Integer limit, String after) {
    int size = Cursors.size(limit);
    Person person = SubscriptionController.person();
    String list = LIST + " " + state + " " + accountId + " " + person.customer();
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    List<Entry> found = orders.page(OrderBodies.state(state), accountId, person, last, size + 1);
    OrderPage page = new OrderPage(found.stream().limit(size).map(OrderBodies::entry).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).id().toString()))
            : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.ORDER_CREATE, partToo = true)
  public ResponseEntity<Order> createOrder(String idempotencyKey, NewOrder wanted) {
    return answer(
        HttpStatus.CREATED, orders.create(wanted.getAccountId(), SubscriptionController.person()));
  }

  @Override
  @RequiresPermission(value = Permission.ORDER_READ, partToo = true)
  public ResponseEntity<Order> readOrder(UUID id) {
    return answer(HttpStatus.OK, orders.order(id, SubscriptionController.person()));
  }

  @Override
  @RequiresPermission(value = Permission.ORDER_CREATE, partToo = true)
  public ResponseEntity<Order> replaceOrderItems(UUID id, OrderItems wanted, String ifMatch) {
    if (wanted.getItems().size() > MOST_ITEMS) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "items-invalid", "An order has up to 50 items.");
    }
    Instant now = clock.instant();
    List<OrderItem> items =
        wanted.getItems().stream().map(wish -> OrderBodies.item(wish, now)).toList();
    return answer(
        HttpStatus.OK,
        orders.items(id, EntityTags.version(ifMatch), items, SubscriptionController.person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.ORDER_CREATE, partToo = true)
  public ResponseEntity<Order> previewOrder(UUID id, String idempotencyKey) {
    return answer(HttpStatus.OK, orders.preview(id, SubscriptionController.person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.ORDER_CREATE, partToo = true)
  public ResponseEntity<Order> submitOrder(
      UUID id, String idempotencyKey, String ifMatch, UUID replacesOrderId) {
    return answer(
        HttpStatus.ACCEPTED,
        orders.submit(
            id, EntityTags.version(ifMatch), replacesOrderId, SubscriptionController.person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.ORDER_CREDIT_RELEASE)
  public ResponseEntity<Order> releaseOrder(
      UUID id, String idempotencyKey, OrderRelease release, String ifMatch) {
    String reason = release.getReason().strip();
    if (reason.isEmpty() || reason.length() > LONGEST_REASON) {
      throw Problems.refusal(
          HttpStatus.UNPROCESSABLE_CONTENT, "reason-invalid", "Say why in 1 to 500 characters.");
    }
    return answer(
        HttpStatus.OK,
        orders.release(id, EntityTags.version(ifMatch), reason, SubscriptionController.person()));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.ORDER_CREATE, partToo = true)
  public ResponseEntity<Order> cancelOrder(UUID id, String idempotencyKey) {
    OrderView cancelled = orders.cancel(id, null, SubscriptionController.person());
    boolean over = cancelled.order().state() == dev.chargeline.commerce.domain.OrderState.CANCELLED;
    return answer(over ? HttpStatus.OK : HttpStatus.ACCEPTED, cancelled);
  }

  private ResponseEntity<Order> answer(HttpStatus status, OrderView view) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(view.order().version()))
        .body(
            OrderBodies.order(
                view, SubscriptionController.person().customer() == null, clock.instant()));
  }
}
