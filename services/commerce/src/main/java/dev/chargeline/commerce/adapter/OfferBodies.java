package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.Allowance;
import dev.chargeline.commerce.adapter.generated.CustomerSegment;
import dev.chargeline.commerce.adapter.generated.FieldError;
import dev.chargeline.commerce.adapter.generated.FixedPrice;
import dev.chargeline.commerce.adapter.generated.Offering;
import dev.chargeline.commerce.adapter.generated.OfferingHistory;
import dev.chargeline.commerce.adapter.generated.OfferingKind;
import dev.chargeline.commerce.adapter.generated.OfferingTerms;
import dev.chargeline.commerce.adapter.generated.OfferingVersion;
import dev.chargeline.commerce.adapter.generated.PriceWithTax;
import dev.chargeline.commerce.adapter.generated.RatingGroup;
import dev.chargeline.commerce.adapter.generated.SaleState;
import dev.chargeline.commerce.adapter.generated.SalesChannel;
import dev.chargeline.commerce.adapter.generated.SellableOffering;
import dev.chargeline.commerce.adapter.generated.TaxCategory;
import dev.chargeline.commerce.adapter.generated.UsagePrice;
import dev.chargeline.commerce.adapter.generated.VersionState;
import dev.chargeline.commerce.adapter.generated.VersionSummary;
import dev.chargeline.commerce.application.Catalog;
import dev.chargeline.commerce.application.TaxDisplay;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferVersion;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class OfferBodies {

  private static final int USAGE_DIGITS = 2;

  private final TaxDisplay tax;

  OfferBodies(TaxDisplay tax) {
    this.tax = tax;
  }

  List<TaxCategory> taxCategories() {
    return tax.displayRate().entrySet().stream()
        .map(rate -> new TaxCategory(rate.getKey(), rate.getValue().toPlainString()))
        .toList();
  }

  Offering listed(Catalog.Listed offer) {
    return new Offering(
            offer.id(),
            offer.code(),
            kind(offer.kind()),
            offer.name(),
            offer.currency(),
            VersionState.valueOf(offer.state().name()),
            offer.draftWaiting())
        .monthlyPrice(
            offer.monthlyPrice() == null
                ? null
                : money(offer.monthlyPrice(), OfferVersion.digitsOf(offer.currency())))
        .sale(sale(offer.sale()))
        .sellableFrom(offer.sellableFrom());
  }

  OfferingHistory history(UUID id, List<Catalog.Summary> versions) {
    return new OfferingHistory(
        id,
        versions.getFirst().code(),
        kind(versions.getFirst().kind()),
        versions.stream()
            .map(
                version ->
                    new VersionSummary(
                            version.id(),
                            version.number(),
                            VersionState.valueOf(version.state().name()),
                            version.name())
                        .sale(sale(version.sale()))
                        .sellableFrom(version.sellableFrom())
                        .sellableTo(version.sellableTo()))
            .toList());
  }

  OfferingVersion version(Catalog.Checked checked, Instant now) {
    OfferVersion version = checked.version();
    OfferTerms terms = version.terms();
    return new OfferingVersion(
            version.id(),
            version.offeringId(),
            version.code(),
            kind(version.kind()),
            version.number(),
            VersionState.valueOf(version.state().name()),
            String.valueOf(version.revision()),
            version.currency(),
            terms(terms, version.currencyDigits()),
            checked.subscribers(),
            errors(checked.faults()))
        .sale(
            sale(
                OfferVersion.Sale.of(
                    version.state(), terms.sellableFrom(), version.sellableTo(), now)))
        .monthlyPrice(withTax(terms.monthlyPrice(), version.currencyDigits()))
        .oneTimePrice(withTax(terms.oneTimePrice(), version.currencyDigits()))
        .sellableTo(version.sellableTo())
        .publishedBy(version.publishedBy())
        .publishedAt(version.publishedAt())
        .retiredAt(version.retiredAt());
  }

  SellableOffering sellable(OfferVersion version) {
    OfferTerms terms = version.terms();
    return new SellableOffering(
            version.id(),
            version.offeringId(),
            version.code(),
            kind(version.kind()),
            version.number(),
            terms(terms, version.currencyDigits()))
        .monthlyPrice(withTax(terms.monthlyPrice(), version.currencyDigits()))
        .oneTimePrice(withTax(terms.oneTimePrice(), version.currencyDigits()));
  }

  static List<FieldError> errors(List<Fault> faults) {
    return faults.stream()
        .map(fault -> new FieldError(fault.code(), fault.pointer(), fault.detail()))
        .toList();
  }

  private PriceWithTax withTax(OfferTerms.FixedPrice price, int digits) {
    return price == null
        ? null
        : tax.withTax(price.amount(), price.taxCategory(), digits)
            .map(gross -> new PriceWithTax(money(price.amount(), digits), gross.toPlainString()))
            .orElse(null);
  }

  private static OfferingTerms terms(OfferTerms terms, int digits) {
    return new OfferingTerms(
            terms.name(),
            terms.description(),
            terms.channels().stream().map(channel -> SalesChannel.valueOf(channel.name())).toList(),
            terms.segments().stream()
                .map(segment -> CustomerSegment.valueOf(segment.name()))
                .toList(),
            terms.requiresCodes(),
            terms.usagePrices().stream()
                .map(
                    price ->
                        new UsagePrice(
                            RatingGroup.fromValue(price.ratingGroup()),
                            money(price.amount(), USAGE_DIGITS),
                            price.stepUnits(),
                            price.minimumUnits(),
                            price.taxCategory()))
                .toList(),
            terms.allowances().stream()
                .map(
                    allowance ->
                        new Allowance(
                            allowance.ratingGroups().stream().map(RatingGroup::fromValue).toList(),
                            allowance.amount(),
                            allowance.shareable(),
                            allowance.stopWhenEmpty()))
                .toList())
        .speedProfile(terms.speedProfile())
        .sellableFrom(terms.sellableFrom())
        .monthlyPrice(fixed(terms.monthlyPrice(), digits))
        .oneTimePrice(fixed(terms.oneTimePrice(), digits));
  }

  private static FixedPrice fixed(OfferTerms.FixedPrice price, int digits) {
    return price == null
        ? null
        : new FixedPrice(money(price.amount(), digits), price.taxCategory());
  }

  static String money(BigDecimal amount, int digits) {
    BigDecimal shortest = amount.stripTrailingZeros();
    return shortest.setScale(Math.max(shortest.scale(), digits)).toPlainString();
  }

  private static OfferingKind kind(dev.chargeline.commerce.domain.OfferKind kind) {
    return OfferingKind.valueOf(kind.name());
  }

  private static SaleState sale(OfferVersion.Sale sale) {
    return sale == null ? null : SaleState.valueOf(sale.name());
  }
}
