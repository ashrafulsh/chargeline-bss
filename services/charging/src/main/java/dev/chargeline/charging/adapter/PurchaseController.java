package dev.chargeline.charging.adapter;

import static dev.chargeline.charging.adapter.ChargingProblems.given;

import dev.chargeline.charging.adapter.generated.NewPurchase;
import dev.chargeline.charging.adapter.generated.Purchase;
import dev.chargeline.charging.adapter.generated.PurchaseCancel;
import dev.chargeline.charging.adapter.generated.PurchasesApi;
import dev.chargeline.charging.application.Purchases;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(value = Kind.SERVICE_PATH, role = "svc-commerce")
class PurchaseController implements PurchasesApi {

  private final Purchases purchases;

  PurchaseController(Purchases purchases) {
    this.purchases = purchases;
  }

  @Override
  public ResponseEntity<Purchase> purchase(UUID tenantId, NewPurchase wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                purchases.buy(
                    new Purchases.Wish(
                        given(wanted.getOrderItemId()),
                        given(wanted.getAccountId()),
                        given(wanted.getSubscriptionId()),
                        given(wanted.getOfferingVersionId())))));
  }

  @Override
  public ResponseEntity<Purchase> cancelPurchase(
      UUID tenantId, UUID orderItemId, PurchaseCancel wanted) {
    return ResponseEntity.ok(
        shown(
            purchases.cancel(
                orderItemId, given(wanted.getAccountId()), given(wanted.getSubscriptionId()))));
  }

  private static Purchase shown(Purchases.Purchase purchase) {
    return new Purchase(
            purchase.orderItemId(), Purchase.StateEnum.fromValue(purchase.state().name()))
        .chargeId(purchase.chargeId());
  }
}
