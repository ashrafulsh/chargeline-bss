package dev.chargeline.commerce.application;

import static dev.chargeline.commerce.domain.UsageGroup.FIXED_DATA;
import static dev.chargeline.commerce.domain.UsageGroup.HOME_DATA;
import static dev.chargeline.commerce.domain.UsageGroup.ROAMING_DATA;
import static dev.chargeline.commerce.domain.UsageGroup.SMS;
import static dev.chargeline.commerce.domain.UsageGroup.VOICE;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.OfferKind;
import dev.chargeline.commerce.domain.OfferRefused;
import dev.chargeline.commerce.domain.OfferRefused.Reason;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferTerms.Allowance;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OfferTerms.UsagePrice;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.commerce.domain.UsageGroup;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.TenantDirectory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("demo")
class DemoCatalog {

  private record Offer(String code, OfferKind kind, OfferTerms terms) {}

  private record Shop(String slug, String zone, List<Offer> offers) {}

  private static final Logger LOG = LoggerFactory.getLogger(DemoCatalog.class);
  private static final LocalDate OPENING = LocalDate.of(2026, 7, 1);
  private static final Duration PAUSE = Duration.ofSeconds(2);
  private static final long GIB = 1L << 30;
  private static final long DATA_STEP = 100 * 1024;

  private static final List<Shop> SHOPS =
      List.of(
          new Shop("larkfield", "Europe/Berlin", larkfield("DEMO-STD")),
          new Shop("quillon", "America/New_York", quillon("DEMO-STATE")));

  private final TenantDirectory operators;
  private final OfferTable table;
  private final ShelfCache shelves;
  private final TaxDisplay tax;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Outbox outbox;

  DemoCatalog(
      TenantDirectory operators,
      OfferTable table,
      ShelfCache shelves,
      TaxDisplay tax,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox) {
    this.operators = operators;
    this.table = table;
    this.shelves = shelves;
    this.tax = tax;
    this.transaction = transaction;
    this.audit = audit;
    this.outbox = outbox;
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    Thread.ofVirtual().name("demo-catalog").start(this::fillWhenTheOperatorsAreThere);
  }

  private void fillWhenTheOperatorsAreThere() {
    List<Shop> waiting = SHOPS;
    while (!waiting.isEmpty()) {
      waiting = waiting.stream().filter(Predicate.not(this::filled)).toList();
      try {
        Thread.sleep(PAUSE);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  private boolean filled(Shop shop) {
    try {
      return operators
          .activeBySlug(shop.slug())
          .map(operator -> TenantContext.call(operator, () -> fill(shop)))
          .orElse(false);
    } catch (RuntimeException failed) {
      LOG.warn("The demo offers of {} are tried again", shop.slug(), failed);
      return false;
    }
  }

  private boolean fill(Shop shop) {
    Clock opening =
        Clock.fixed(OPENING.atStartOfDay(ZoneId.of(shop.zone())).toInstant(), ZoneOffset.UTC);
    Catalog catalog = new Catalog(table, shelves, tax, transaction, audit, outbox, opening);
    shop.offers().forEach(offer -> sell(catalog, offer));
    shelves.renew();
    return true;
  }

  private void sell(Catalog catalog, Offer offer) {
    try {
      transaction.executeWithoutResult(
          status -> {
            var draft = catalog.create(offer.code(), offer.kind(), offer.terms().name()).version();
            var ready = catalog.save(draft.id(), draft.revision(), offer.terms()).version();
            catalog.publish(ready.id(), ready.revision(), "demo");
          });
    } catch (OfferRefused refused) {
      if (refused.reason() != Reason.CODE_TAKEN) {
        throw refused;
      }
    }
  }

  private static List<Offer> larkfield(String tax) {
    List<UsagePrice> mobile = mobile(tax);
    return List.of(
        new Offer(
            "LK-POST-20",
            OfferKind.POSTPAID,
            monthly("Field 20", "For everyday use", "MB-50", "20.00", tax)
                .apply(mobile, allowances(5, 300, 100, false))),
        new Offer(
            "LK-POST-35",
            OfferKind.POSTPAID,
            monthly("Field 35", "For a family, extra lines share it", "MB-300", "35.00", tax)
                .apply(mobile, allowances(40, 1000, 500, true))),
        new Offer(
            "LK-LINE-10",
            OfferKind.POSTPAID,
            monthly(
                    "Extra line",
                    "Uses what Field 35 includes",
                    "MB-300",
                    "10.00",
                    tax,
                    "LK-POST-35")
                .apply(mobile, List.of())),
        new Offer(
            "LK-PRE-10",
            OfferKind.PREPAID,
            monthly("Pocket 10", "Paid before it is used", "MB-50", "10.00", tax)
                .apply(mobile, allowances(3, 100, 50, false))),
        new Offer(
            "LK-ADD-5G",
            OfferKind.ADDON,
            terms(
                "Extra 5 GiB",
                "Until the end of the billing month",
                null,
                List.of("LK-POST-20", "LK-POST-35", "LK-PRE-10"),
                null,
                price("4.99", tax),
                List.of(),
                List.of(new Allowance(List.of(HOME_DATA.code()), 5 * GIB, false, true)))),
        new Offer(
            "LK-BB-250",
            OfferKind.BROADBAND,
            monthly("Home Fibre 250", "Without a limit", "FB-250", "29.99", tax)
                .apply(List.of(usage(FIXED_DATA, "0", DATA_STEP, 0, tax)), List.of())));
  }

  private static List<Offer> quillon(String tax) {
    return List.of(
        new Offer(
            "QW-UNL-25",
            OfferKind.POSTPAID,
            monthly("Loop 25", "For everyday use", "MB-100", "25.00", tax)
                .apply(mobile(tax), allowances(10, 500, 200, false))));
  }

  private static BiFunction<List<UsagePrice>, List<Allowance>, OfferTerms> monthly(
      String name, String description, String speed, String amount, String tax, String... needed) {
    return (usage, allowances) ->
        terms(
            name, description, speed, List.of(needed), price(amount, tax), null, usage, allowances);
  }

  private static OfferTerms terms(
      String name,
      String description,
      String speed,
      List<String> needed,
      FixedPrice monthly,
      FixedPrice once,
      List<UsagePrice> usage,
      List<Allowance> allowances) {
    return new OfferTerms(
        name,
        description,
        speed,
        null,
        List.of(SalesChannel.values()),
        List.of(CustomerSegment.values()),
        needed,
        monthly,
        once,
        usage,
        allowances);
  }

  private static List<UsagePrice> mobile(String tax) {
    return List.of(
        usage(HOME_DATA, "0.001", DATA_STEP, 0, tax),
        usage(ROAMING_DATA, "0.002", DATA_STEP, 0, tax),
        usage(VOICE, "0.045", 30, 60, tax),
        usage(SMS, "0.07", 1, 0, tax));
  }

  private static List<Allowance> allowances(
      long gibibytes, long minutes, long messages, boolean shareable) {
    return List.of(
        new Allowance(List.of(HOME_DATA.code()), gibibytes * GIB, shareable, false),
        new Allowance(List.of(VOICE.code()), minutes * 60, shareable, false),
        new Allowance(List.of(SMS.code()), messages, shareable, false));
  }

  private static UsagePrice usage(
      UsageGroup group, String amount, long step, long minimum, String tax) {
    return new UsagePrice(group.code(), new BigDecimal(amount), step, minimum, tax);
  }

  private static FixedPrice price(String amount, String tax) {
    return new FixedPrice(new BigDecimal(amount), tax);
  }
}
