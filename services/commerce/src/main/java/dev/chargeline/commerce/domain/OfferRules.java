package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OfferTerms.Allowance;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OfferTerms.UsagePrice;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class OfferRules {

  public record Surroundings(
      Instant now,
      int currencyDigits,
      Instant newestStart,
      Set<String> publishedCodes,
      Set<String> taxCategories) {}

  public static final Set<String> SPEED_PROFILES = Set.of("MB-50", "MB-100", "MB-300", "FB-250");

  private static final Pattern CODE = Pattern.compile("[A-Z0-9]+(-[A-Z0-9]+)*");
  private static final int LONGEST_CODE = 30;
  private static final int LONGEST_NAME = 80;
  private static final int LONGEST_DESCRIPTION = 500;
  private static final int MOST_ROWS = 20;
  private static final int PRICE_SCALE = 6;
  private static final BigDecimal PRICE_LIMIT = new BigDecimal("1000000000");
  private static final long UNITS_LIMIT = 1_000_000_000_000_000L;
  private static final Duration LATEST = Duration.ofMinutes(5);

  private static final Instant FIRST_START = Instant.parse("2000-01-01T00:00:00Z");
  private static final Instant LAST_START = Instant.parse("9999-12-31T00:00:00Z");

  private final OfferTerms terms;
  private final Surroundings around;
  private final List<Fault> faults = new ArrayList<>();

  private OfferRules(OfferTerms terms, Surroundings around) {
    this.terms = terms;
    this.around = around;
  }

  public static boolean isCode(String code) {
    return code.length() <= LONGEST_CODE && CODE.matcher(code).matches();
  }

  public static List<Fault> onCreating(String code, OfferTerms terms) {
    OfferRules rules = beforePublishing(terms, Set.of());
    rules.identity(code);
    rules.storable();
    return rules.faults;
  }

  public static List<Fault> onSaving(OfferTerms terms, Set<String> taxCategories) {
    OfferRules rules = beforePublishing(terms, taxCategories);
    rules.storable();
    return rules.faults;
  }

  private static OfferRules beforePublishing(OfferTerms terms, Set<String> taxCategories) {
    return new OfferRules(
        terms, new Surroundings(null, PRICE_SCALE, null, Set.of(), taxCategories));
  }

  public static List<Fault> onPublishing(
      String code, OfferKind kind, OfferTerms terms, Surroundings around) {
    OfferRules rules = new OfferRules(terms, around);
    rules.identity(code);
    rules.storable();
    rules.sale(kind);
    rules.needs(code, kind);
    rules.priced();
    return rules.faults;
  }

  private void identity(String code) {
    refuse(!isCode(code), "code.invalid", "/code", "Use capital letters, digits and hyphens.");
    refuse(terms.name().isBlank(), "name.missing", "/name", "Give the offer a name.");
  }

  private void storable() {
    refuse(
        terms.name().length() > LONGEST_NAME,
        "name.too-long",
        "/name",
        "A name has up to 80 characters.");
    refuse(
        terms.description().length() > LONGEST_DESCRIPTION,
        "description.too-long",
        "/description",
        "A description has up to 500 characters.");
    refuse(
        terms.speedProfile() != null && !SPEED_PROFILES.contains(terms.speedProfile()),
        "speed-profile.unknown",
        "/speedProfile",
        "Choose one of the speeds the network knows.");
    refuse(
        terms.requiresCodes().size() > MOST_ROWS
            || !terms.requiresCodes().stream().allMatch(OfferRules::isCode),
        "requires.invalid",
        "/requiresCodes",
        "Name up to 20 offers by their codes.");
    refuse(
        terms.sellableFrom() != null
            && (terms.sellableFrom().isBefore(FIRST_START)
                || terms.sellableFrom().isAfter(LAST_START)),
        "sellable-from.invalid",
        "/sellableFrom",
        "Choose a start between the years 2000 and 9999.");
    fixed(terms.monthlyPrice(), "/monthlyPrice");
    fixed(terms.oneTimePrice(), "/oneTimePrice");
    usage();
    allowances();
  }

  private void fixed(FixedPrice price, String place) {
    if (price == null) {
      return;
    }
    amount(price.amount(), place);
    if (isStorable(price.amount())) {
      refuse(
          scale(price.amount()) > around.currencyDigits(),
          "price.digits",
          place + "/amount",
          "This currency has " + around.currencyDigits() + " digits after the point.");
    }
    category(price.taxCategory(), place);
  }

  private void usage() {
    refuse(
        terms.usagePrices().size() > MOST_ROWS,
        "usage.too-many",
        "/usagePrices",
        "An offer has up to 20 usage prices.");
    Set<Integer> seen = new HashSet<>();
    for (int row = 0; row < terms.usagePrices().size(); row++) {
      UsagePrice price = terms.usagePrices().get(row);
      String place = "/usagePrices/" + row;
      group(price.ratingGroup(), place + "/ratingGroup");
      refuse(
          !seen.add(price.ratingGroup()),
          "usage.twice",
          place + "/ratingGroup",
          "This usage has a price already.");
      amount(price.amount(), place);
      boolean stepFits = price.stepUnits() >= 1 && price.stepUnits() <= UNITS_LIMIT;
      refuse(!stepFits, "usage.step", place + "/stepUnits", "A step is at least one unit long.");
      refuse(
          price.minimumUnits() < 0
              || price.minimumUnits() > UNITS_LIMIT
              || (stepFits && price.minimumUnits() % price.stepUnits() != 0),
          "usage.minimum",
          place + "/minimumUnits",
          "The minimum is zero or a whole number of steps.");
      category(price.taxCategory(), place);
    }
  }

  private void allowances() {
    refuse(
        terms.allowances().size() > MOST_ROWS,
        "allowance.too-many",
        "/allowances",
        "An offer has up to 20 allowances.");
    for (int row = 0; row < terms.allowances().size(); row++) {
      Allowance allowance = terms.allowances().get(row);
      String place = "/allowances/" + row;
      refuse(
          allowance.ratingGroups().isEmpty(),
          "allowance.group-missing",
          place + "/ratingGroups",
          "Choose what this allowance covers.");
      allowance.ratingGroups().forEach(group -> group(group, place + "/ratingGroups"));
      refuse(
          units(allowance.ratingGroups()).size() > 1,
          "allowance.mixed-units",
          place + "/ratingGroups",
          "Data, calls and messages need an allowance each.");
      refuse(
          allowance.amount() < 1 || allowance.amount() > UNITS_LIMIT,
          "allowance.amount",
          place + "/amount",
          "An allowance is a whole number of units above zero.");
    }
  }

  private void amount(BigDecimal amount, String place) {
    refuse(amount.signum() < 0, "price.negative", place + "/amount", "A price is zero or more.");
    refuse(
        amount.compareTo(PRICE_LIMIT) >= 0,
        "price.too-large",
        place + "/amount",
        "A price is below 1,000,000,000.");
    refuse(
        scale(amount) > PRICE_SCALE,
        "price.scale",
        place + "/amount",
        "A price has up to 6 digits after the point.");
  }

  private static boolean isStorable(BigDecimal amount) {
    return amount.signum() >= 0
        && amount.compareTo(PRICE_LIMIT) < 0
        && scale(amount) <= PRICE_SCALE;
  }

  private void category(String category, String place) {
    refuse(
        !around.taxCategories().contains(category),
        "tax-category.unknown",
        place + "/taxCategory",
        "Choose one of the tax categories.");
  }

  private void group(int code, String place) {
    refuse(
        UsageGroup.ofCode(code).isEmpty(),
        "rating-group.unknown",
        place,
        "There is no rating group " + code + ".");
  }

  private void sale(OfferKind kind) {
    refuse(
        terms.channels().isEmpty(),
        "channels.missing",
        "/channels",
        "Choose where the offer is sold.");
    refuse(
        terms.segments().isEmpty(),
        "segments.missing",
        "/segments",
        "Choose who may buy the offer.");
    refuse(
        kind != OfferKind.ADDON && terms.speedProfile() == null,
        "speed-profile.missing",
        "/speedProfile",
        "Choose the speed the network gives.");
    Instant start = terms.sellableFrom();
    refuse(
        start != null && start.isBefore(around.now().minus(LATEST)),
        "sellable-from.past",
        "/sellableFrom",
        "The start is in the past. Leave it empty to start at once.");
    refuse(
        around.newestStart() != null
            && !(start == null ? around.now() : start).isAfter(around.newestStart()),
        "sellable-from.overlaps",
        "/sellableFrom",
        "Start later than the version that is published already.");
  }

  private void needs(String code, OfferKind kind) {
    refuse(
        kind == OfferKind.ADDON && terms.requiresCodes().isEmpty(),
        "requires.missing",
        "/requiresCodes",
        "Name the offers this add-on belongs to.");
    refuse(
        terms.requiresCodes().contains(code),
        "requires.self",
        "/requiresCodes",
        "An offer cannot need itself.");
    List<String> unknown =
        terms.requiresCodes().stream()
            .filter(needed -> !needed.equals(code) && !around.publishedCodes().contains(needed))
            .toList();
    refuse(
        !unknown.isEmpty(),
        "requires.unknown",
        "/requiresCodes",
        "Not published yet: " + String.join(", ", unknown) + ".");
  }

  private void priced() {
    refuse(
        terms.monthlyPrice() == null
            && terms.oneTimePrice() == null
            && terms.usagePrices().isEmpty(),
        "price.missing",
        "/monthlyPrice",
        "Give the offer at least one price. A price of 0 means free.");
    Set<Integer> priced =
        terms.usagePrices().stream().map(UsagePrice::ratingGroup).collect(Collectors.toSet());
    for (int row = 0; row < terms.allowances().size(); row++) {
      Allowance allowance = terms.allowances().get(row);
      refuse(
          !allowance.stopWhenEmpty() && !priced.containsAll(allowance.ratingGroups()),
          "allowance.unpriced",
          "/allowances/" + row,
          "Give this usage a price for afterwards, or let it stop when the allowance is empty.");
    }
  }

  private static Set<UsageGroup.Unit> units(Collection<Integer> groups) {
    return groups.stream()
        .flatMap(group -> UsageGroup.ofCode(group).stream())
        .map(UsageGroup::unit)
        .collect(Collectors.toSet());
  }

  private static int scale(BigDecimal amount) {
    return Math.max(0, amount.stripTrailingZeros().scale());
  }

  private void refuse(boolean wrong, String code, String pointer, String detail) {
    if (wrong) {
      faults.add(new Fault(code, pointer, detail));
    }
  }
}
