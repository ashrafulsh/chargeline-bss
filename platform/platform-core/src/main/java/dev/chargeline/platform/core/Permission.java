package dev.chargeline.platform.core;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public enum Permission {
  USER_MANAGE("user.manage", Set.of("tenant-admin"), Set.of()),
  CATALOG_READ(
      "catalog.read",
      Set.of(
          "tenant-admin",
          "catalog-manager",
          "agent",
          "agent-supervisor",
          "order-operator",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor"),
      Set.of("customer", "partner-api")),
  CATALOG_WRITE("catalog.write", Set.of("catalog-manager"), Set.of()),
  CATALOG_PUBLISH("catalog.publish", Set.of("catalog-manager"), Set.of()),
  CUSTOMER_READ(
      "customer.read",
      Set.of(
          "agent",
          "agent-supervisor",
          "order-operator",
          "billing-operator",
          "finance-controller",
          "auditor"),
      Set.of("customer")),
  NOTE_READ(
      "note.read",
      Set.of(
          "agent",
          "agent-supervisor",
          "order-operator",
          "billing-operator",
          "finance-controller",
          "auditor"),
      Set.of()),
  NOTE_WRITE("note.write", Set.of("agent", "agent-supervisor", "billing-operator"), Set.of()),
  CUSTOMER_WRITE("customer.write", Set.of("agent", "agent-supervisor"), Set.of("customer")),
  CUSTOMER_REVEAL_SENSITIVE(
      "customer.reveal-sensitive", Set.of("agent-supervisor"), Set.of("customer")),
  CUSTOMER_ERASE("customer.erase", Set.of("agent-supervisor"), Set.of()),
  ORDER_CREATE(
      "order.create",
      Set.of("agent", "agent-supervisor", "order-operator"),
      Set.of("customer", "partner-api")),
  PARTNER_LINK("partner.link", Set.of("agent-supervisor"), Set.of()),
  ORDER_READ(
      "order.read",
      Set.of("agent", "agent-supervisor", "order-operator", "ra-analyst", "auditor"),
      Set.of("customer", "partner-api")),
  ORDER_FALLOUT_RESOLVE("order.fallout.resolve", Set.of("order-operator"), Set.of()),
  SUBSCRIPTION_CHANGE(
      "subscription.change",
      Set.of("agent", "agent-supervisor", "order-operator"),
      Set.of("customer")),
  BALANCE_READ(
      "balance.read",
      Set.of(
          "agent",
          "agent-supervisor",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor"),
      Set.of("customer", "partner-api")),
  BALANCE_ADJUST_REQUEST("balance.adjust.request", Set.of("agent", "agent-supervisor"), Set.of()),
  BALANCE_ADJUST_APPROVE(
      "balance.adjust.approve", Set.of("agent-supervisor", "finance-controller"), Set.of()),
  USAGE_READ(
      "usage.read",
      Set.of(
          "agent",
          "agent-supervisor",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor"),
      Set.of("customer")),
  USAGE_UNFUNDED_READ(
      "usage.unfunded.read",
      Set.of("billing-operator", "finance-controller", "ra-analyst", "auditor"),
      Set.of()),
  USAGE_CORRECT("usage.correct", Set.of("billing-operator"), Set.of()),
  USAGE_CORRECT_APPROVE("usage.correct.approve", Set.of("finance-controller"), Set.of()),
  CAP_LIFT("cap.lift", Set.of("agent", "agent-supervisor"), Set.of("customer")),
  SUBSCRIPTION_FRAUD_SUSPEND("subscription.fraud-suspend", Set.of("agent-supervisor"), Set.of()),
  ORDER_CREDIT_RELEASE("order.credit.release", Set.of("agent-supervisor"), Set.of()),
  RESOURCE_IMPORT("resource.import", Set.of("order-operator"), Set.of()),
  CARE_INVITE("care.invite", Set.of("agent", "agent-supervisor"), Set.of()),
  TEMPLATE_MANAGE("template.manage", Set.of("tenant-admin"), Set.of()),
  MEDIATION_OPERATE("mediation.operate", Set.of("billing-operator", "ra-analyst"), Set.of()),
  MEDIATION_DISCARD_APPROVE("mediation.discard.approve", Set.of("finance-controller"), Set.of()),
  BILLRUN_OPERATE("billrun.operate", Set.of("billing-operator"), Set.of()),
  BILLRUN_APPROVE("billrun.approve", Set.of("finance-controller"), Set.of()),
  INVOICE_READ(
      "invoice.read",
      Set.of(
          "agent",
          "agent-supervisor",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor"),
      Set.of("customer", "partner-api")),
  PAYMENT_TAKE(
      "payment.take", Set.of("agent", "agent-supervisor", "billing-operator"), Set.of("customer")),
  PAYMENT_REFUND_REQUEST(
      "payment.refund.request", Set.of("agent", "agent-supervisor", "billing-operator"), Set.of()),
  PAYMENT_REFUND_APPROVE("payment.refund.approve", Set.of("finance-controller"), Set.of()),
  SETTLEMENT_OPERATE("settlement.operate", Set.of("billing-operator"), Set.of()),
  TAX_MANAGE("tax.manage", Set.of("finance-controller"), Set.of()),
  DISPUTE_OPEN(
      "dispute.open", Set.of("agent", "agent-supervisor", "billing-operator"), Set.of("customer")),
  DISPUTE_DECIDE("dispute.decide", Set.of("agent-supervisor", "billing-operator"), Set.of()),
  ADJUSTMENT_REQUEST(
      "adjustment.request", Set.of("agent", "agent-supervisor", "billing-operator"), Set.of()),
  ADJUSTMENT_APPROVE("adjustment.approve", Set.of("finance-controller"), Set.of()),
  DUNNING_OPERATE("dunning.operate", Set.of("billing-operator", "finance-controller"), Set.of()),
  DUNNING_WRITEOFF_APPROVE("dunning.writeoff.approve", Set.of("finance-controller"), Set.of()),
  LEDGER_READ("ledger.read", Set.of("finance-controller", "ra-analyst", "auditor"), Set.of()),
  LEDGER_CLOSE("ledger.close", Set.of("finance-controller"), Set.of()),
  ASSURANCE_READ("assurance.read", Set.of("finance-controller", "ra-analyst", "auditor"), Set.of()),
  ASSURANCE_OPERATE("assurance.operate", Set.of("ra-analyst"), Set.of()),
  AUDIT_READ("audit.read", Set.of("auditor"), Set.of()),
  DASHBOARD_USE(
      "dashboard.use",
      Set.of(
          "tenant-admin",
          "catalog-manager",
          "agent",
          "agent-supervisor",
          "order-operator",
          "billing-operator",
          "finance-controller",
          "ra-analyst",
          "auditor"),
      Set.of()),
  DASHBOARD_ADMIN("dashboard.admin", Set.of("tenant-admin"), Set.of()),
  WEBHOOK_MANAGE("webhook.manage", Set.of("tenant-admin"), Set.of("partner-api")),
  CUSTOMER_EXPORT("customer.export", Set.of("agent-supervisor"), Set.of("customer")),
  OPS_DEADLETTER("ops.deadletter", Set.of("platform-admin"), Set.of()),
  OPS_REINDEX("ops.reindex", Set.of("platform-admin"), Set.of());

  private final String code;
  private final Set<String> wholeTenant;
  private final Set<String> partOnly;

  Permission(String code, Set<String> wholeTenant, Set<String> partOnly) {
    this.code = code;
    this.wholeTenant = wholeTenant;
    this.partOnly = partOnly;
  }

  public String code() {
    return code;
  }

  public boolean isHeldBy(Collection<String> roles) {
    return roles.stream().anyMatch(wholeTenant::contains);
  }

  public boolean isHeldForAPartBy(Collection<String> roles) {
    return roles.stream().anyMatch(partOnly::contains);
  }

  public static List<String> codesOf(Collection<String> roles) {
    return Arrays.stream(values())
        .filter(permission -> permission.isHeldBy(roles) || permission.isHeldForAPartBy(roles))
        .map(Permission::code)
        .toList();
  }
}
