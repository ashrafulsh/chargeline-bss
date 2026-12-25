package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Charges {

  public static final EventTopic TOPIC = EventTopic.kept("charging.charge.v1", Duration.ofDays(45));

  public enum MoneyIn {
    TOPUP,
    MANUAL,
    REFUND
  }

  private record Recorded(
      UUID chargeId,
      UUID accountId,
      UUID subscriptionId,
      Account.Kind accountKind,
      Charge.Source source,
      String sourceRef,
      int ratingVersion,
      Integer ratingGroup,
      Instant eventStart,
      Instant eventEnd,
      LocalDate periodStart,
      BigDecimal units,
      BigDecimal allowanceUnits,
      BigDecimal moneyUnits,
      BigDecimal billedUnits,
      BigDecimal net,
      BigDecimal tax,
      BigDecimal gross,
      String currency,
      UUID offeringVersionId,
      String taxCategory,
      UUID reverses,
      long txid) {}

  private record WalletChanged(
      UUID movementId,
      UUID accountId,
      MoneyIn kind,
      String sourceId,
      BigDecimal amount,
      String currency,
      long txid) {}

  private static final String INSERT =
      """
      insert into charge (id, tenant_id, source, source_ref, rating_version, account_id,
        subscription_id, rating_group, event_start, event_end, units, allowance_units, money_units,
        billed_units, net, tax, gross, currency, offering_version_id, tax_category, period_start,
        explanation, reverses)
      select id, :tenant, source, "sourceRef", "ratingVersion", "accountId", "subscriptionId",
        "ratingGroup", "eventStart", "eventEnd", units, "allowanceUnits", "moneyUnits",
        "billedUnits", net, tax, gross, currency, "offeringVersionId", "taxCategory", "periodStart",
        explanation, reverses
      from jsonb_to_recordset(cast(:charges as jsonb)) as made (
        id uuid, source text, "sourceRef" text, "ratingVersion" int, "accountId" uuid,
        "subscriptionId" uuid, "ratingGroup" int, "eventStart" timestamptz, "eventEnd" timestamptz,
        units numeric, "allowanceUnits" numeric, "moneyUnits" numeric, "billedUnits" numeric,
        net numeric, tax numeric, gross numeric, currency text, "offeringVersionId" uuid,
        "taxCategory" text, "periodStart" date, explanation jsonb, reverses uuid)
      """;

  private static final String STANDING =
      """
      select jsonb_build_object(
               'id', id, 'source', source, 'sourceRef', source_ref, 'ratingVersion', rating_version,
               'accountId', account_id, 'subscriptionId', subscription_id,
               'ratingGroup', rating_group, 'eventStart', event_start, 'eventEnd', event_end,
               'units', units::text, 'allowanceUnits', allowance_units::text,
               'moneyUnits', money_units::text, 'billedUnits', billed_units::text,
               'net', net::text, 'tax', tax::text, 'gross', gross::text, 'currency', currency,
               'offeringVersionId', offering_version_id, 'taxCategory', tax_category,
               'periodStart', period_start, 'explanation', explanation, 'reverses', reverses)
        from charge c
       where c.account_id = ? and c.source = ? and c.source_ref = any(?)
         and not exists (
           select from charge back
            where back.tenant_id = c.tenant_id and back.source = 'REVERSAL'
              and back.source_ref = c.id::text and back.event_end = c.event_end)
      """;

  private final JdbcClient database;
  private final Outbox outbox;

  Charges(JdbcClient database, Outbox outbox) {
    this.database = database;
    this.outbox = outbox;
  }

  List<Charge> of(Account account, Charge.Source source, List<String> refs) {
    return database
        .sql(STANDING)
        .params(account.id(), source.name(), refs.toArray(String[]::new))
        .query(String.class)
        .list()
        .stream()
        .map(charge -> Json.MAPPER.readValue(charge, Charge.class))
        .toList();
  }

  void record(Account account, List<Charge> charges) {
    if (charges.isEmpty()) {
      return;
    }
    database
        .sql(INSERT)
        .param("tenant", TenantContext.require())
        .param("charges", Json.text(charges))
        .update();
    outbox.publish(
        TOPIC,
        charges.stream()
            .map(
                charge ->
                    message(
                        account,
                        charge.reverses() == null ? "charge.recorded" : "charge.reversed",
                        event(account, charge)))
            .toList());
  }

  void walletChanged(
      Account account, UUID movement, MoneyIn kind, String source, BigDecimal amount) {
    outbox.publish(
        TOPIC,
        List.of(
            message(
                account,
                "wallet.changed",
                new WalletChanged(
                    movement,
                    account.id(),
                    kind,
                    source,
                    amount,
                    account.currency(),
                    account.txid()))));
  }

  static Message message(Account account, String type, Object data) {
    return new Message(account.id().toString(), type, 1, Json.MAPPER.valueToTree(data));
  }

  private static Recorded event(Account account, Charge charge) {
    return new Recorded(
        charge.id(),
        charge.accountId(),
        charge.subscriptionId(),
        account.kind(),
        charge.source(),
        charge.sourceRef(),
        charge.ratingVersion(),
        charge.ratingGroup(),
        charge.eventStart(),
        charge.eventEnd(),
        charge.periodStart(),
        charge.units(),
        charge.allowanceUnits(),
        charge.moneyUnits(),
        charge.billedUnits(),
        charge.net(),
        charge.tax(),
        charge.gross(),
        charge.currency(),
        charge.offeringVersionId(),
        charge.taxCategory(),
        charge.reverses(),
        account.txid());
  }
}
