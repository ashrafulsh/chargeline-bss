package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.AllowanceUnit;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.charging.domain.Plan.Allowance;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.rating.Rounding;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Plans {

  public record Offer(
      UUID versionId,
      String code,
      String name,
      String currency,
      List<OfferPrice> prices,
      List<Allowance> allowances) {}

  public record OfferPrice(
      PriceKind kind,
      Integer ratingGroup,
      AllowanceUnit unit,
      BigDecimal pricePerStep,
      Long stepUnits,
      Long minimumUnits,
      String taxCategory) {}

  private record Key(UUID operator, UUID version) {}

  private final JdbcClient database;
  private final TaxRates tax;
  private final Map<Key, Plan> known = new ConcurrentHashMap<>();

  Plans(JdbcClient database, TaxRates tax) {
    this.database = database;
    this.tax = tax;
  }

  public void keep(List<Offer> offers) {
    database
        .sql(
            """
            insert into price_plan_snapshot (offering_version_id, tenant_id, content)
            select distinct on (plan ->> 'versionId') (plan ->> 'versionId')::uuid, :tenant, plan
              from jsonb_array_elements(cast(:plans as jsonb)) as plan
            on conflict do nothing
            """)
        .param("tenant", TenantContext.require())
        .param("plans", Json.text(offers.stream().map(this::plan).toList()))
        .update();
  }

  private Plan plan(Offer offer) {
    int digits = Currency.getInstance(offer.currency()).getDefaultFractionDigits();
    return new Plan(
        offer.versionId(),
        offer.code(),
        offer.name(),
        offer.prices().stream().map(price -> price(price, digits)).toList(),
        offer.allowances());
  }

  private Price price(OfferPrice price, int digits) {
    BigDecimal rate = tax.of(price.taxCategory());
    return new Price(
        price.kind(),
        price.ratingGroup(),
        price.unit(),
        price.pricePerStep(),
        price.kind() == PriceKind.USAGE
            ? Rounding.grossStep(price.pricePerStep(), rate)
            : Rounding.fixedGross(price.pricePerStep(), rate, digits),
        price.stepUnits(),
        price.minimumUnits(),
        price.taxCategory(),
        rate);
  }

  Function<UUID, Plan> of(Collection<UUID> versions) {
    Function<UUID, Optional<Plan>> found = among(versions);
    return version ->
        found
            .apply(version)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "offer version " + version + " is not known here yet"));
  }

  Function<UUID, Optional<Plan>> among(Collection<UUID> versions) {
    UUID operator = TenantContext.require();
    UUID[] missing =
        versions.stream()
            .distinct()
            .filter(version -> !known.containsKey(new Key(operator, version)))
            .toArray(UUID[]::new);
    if (missing.length > 0) {
      known.putAll(
          database
              .sql(
                  "select content::text from price_plan_snapshot where offering_version_id = any(?)")
              .param(missing)
              .query(String.class)
              .list()
              .stream()
              .map(content -> Json.MAPPER.readValue(content, Plan.class))
              .collect(
                  Collectors.toMap(
                      plan -> new Key(operator, plan.versionId()), Function.identity())));
    }
    return version -> Optional.ofNullable(known.get(new Key(operator, version)));
  }
}
