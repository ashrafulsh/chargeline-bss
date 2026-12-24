package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.OfferingTerms;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.OfferRefused;
import dev.chargeline.commerce.domain.OfferRefused.Reason;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferTerms.Allowance;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OfferTerms.UsagePrice;
import dev.chargeline.commerce.domain.SalesChannel;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

final class TermsReader {

  private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,20}(\\.[0-9]{1,20})?");
  private static final int MOST_ROWS = 100;

  private final List<Fault> faults = new ArrayList<>();

  static OfferTerms read(OfferingTerms body) {
    TermsReader reader = new TermsReader();
    OfferTerms terms = reader.terms(body);
    reader.finish();
    return terms;
  }

  private void finish() {
    if (!faults.isEmpty()) {
      throw new OfferRefused(Reason.INVALID, faults);
    }
  }

  private OfferTerms terms(OfferingTerms body) {
    return new OfferTerms(
        body.getName(),
        body.getDescription(),
        body.getSpeedProfile(),
        body.getSellableFrom(),
        choices(
            body.getChannels(),
            "/channels",
            (channel, place) -> SalesChannel.valueOf(channel.name())),
        choices(
            body.getSegments(),
            "/segments",
            (segment, place) -> CustomerSegment.valueOf(segment.name())),
        choices(body.getRequiresCodes(), "/requiresCodes", (code, place) -> code),
        fixed(body.getMonthlyPrice(), "/monthlyPrice"),
        fixed(body.getOneTimePrice(), "/oneTimePrice"),
        rows(
            body.getUsagePrices(),
            "/usagePrices",
            (price, place) ->
                new UsagePrice(
                    price.getRatingGroup().getValue(),
                    amount(price.getAmount(), place + "/amount"),
                    price.getStepUnits(),
                    price.getMinimumUnits(),
                    price.getTaxCategory())),
        rows(
            body.getAllowances(),
            "/allowances",
            (allowance, place) ->
                new Allowance(
                    choices(
                        allowance.getRatingGroups(),
                        place + "/ratingGroups",
                        (group, at) -> group.getValue()),
                    allowance.getAmount(),
                    allowance.getShareable(),
                    allowance.getStopWhenEmpty())));
  }

  private <A, B> List<B> rows(List<A> rows, String pointer, BiFunction<A, String, B> read) {
    if (rows.size() > MOST_ROWS) {
      faults.add(new Fault("list.too-long", pointer, "This list is too long."));
      return List.of();
    }
    return IntStream.range(0, rows.size())
        .mapToObj(row -> read.apply(rows.get(row), pointer + "/" + row))
        .toList();
  }

  private <A, B> List<B> choices(List<A> rows, String pointer, BiFunction<A, String, B> read) {
    return rows(rows, pointer, read).stream().distinct().toList();
  }

  private FixedPrice fixed(
      dev.chargeline.commerce.adapter.generated.FixedPrice price, String pointer) {
    return price == null
        ? null
        : new FixedPrice(amount(price.getAmount(), pointer + "/amount"), price.getTaxCategory());
  }

  private BigDecimal amount(String text, String pointer) {
    if (AMOUNT.matcher(text).matches()) {
      return new BigDecimal(text);
    }
    faults.add(
        new Fault("price.invalid", pointer, "Write a price with digits and a point, like 20.00."));
    return BigDecimal.ZERO;
  }
}
