package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.platform.core.ProrationRule.Period;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

public record PricePreview(List<Row> rows, Money now, Money monthly) {

  public record Money(BigDecimal net, BigDecimal gross) {

    Money plus(Money other) {
      return new Money(net.add(other.net), gross.add(other.gross));
    }

    Money minus(Money other) {
      return new Money(net.subtract(other.net), gross.subtract(other.gross));
    }
  }

  public record Row(UUID item, LocalDate from, LocalDate until, Money now, Money monthly) {}

  @FunctionalInterface
  public interface Tax {
    BigDecimal gross(BigDecimal net, String category);
  }

  private record Calculator(OrderScene scene, Tax tax, Period period, int digits, Money zero) {

    Row row(OrderItem item) {
      LocalDate from = startOf(item);
      LocalDate until = from.isBefore(period.end()) ? period.end() : null;
      OfferVersion offer = scene.offer(item);
      return switch (item.action()) {
        case ADD -> {
          Money once = full(offer.terms().oneTimePrice());
          Money rest = rest(offer, from);
          yield new Row(item.id(), from, until, once.plus(rest), monthly(offer));
        }
        case MODIFY ->
            new Row(
                item.id(),
                from,
                until,
                rest(offer, from).minus(rest(running(item), from)),
                monthly(offer));
        case DELETE -> new Row(item.id(), from, until, zero.minus(rest(running(item), from)), zero);
        case NO_CHANGE, SET_STATE -> throw new IllegalArgumentException("has no price");
      };
    }

    private LocalDate startOf(OrderItem item) {
      return switch (item.start()) {
        case NOW -> scene.account().today(scene.now());
        case NEXT_CYCLE -> period.end();
        case ON_DATE -> {
          LocalDate today = scene.account().today(scene.now());
          yield item.on().isBefore(today) ? today : item.on().plusDays(1);
        }
      };
    }

    private OfferVersion running(OrderItem item) {
      return scene
          .line(item.lineId())
          .flatMap(line -> line.offerAt(scene.now()))
          .map(offer -> scene.offers().get(offer.versionId()))
          .orElse(null);
    }

    private Money monthly(OfferVersion offer) {
      return full(offer.terms().monthlyPrice());
    }

    private Money full(FixedPrice price) {
      return price == null ? zero : money(price.amount(), price.taxCategory());
    }

    private Money rest(OfferVersion offer, LocalDate from) {
      if (offer == null || offer.terms().monthlyPrice() == null || !from.isBefore(period.end())) {
        return zero;
      }
      FixedPrice price = offer.terms().monthlyPrice();
      return money(period.rest(price.amount(), from, digits), price.taxCategory());
    }

    private Money money(BigDecimal amount, String category) {
      BigDecimal net = amount.setScale(digits, RoundingMode.HALF_UP);
      return new Money(net, tax.gross(net, category));
    }
  }

  public static PricePreview of(OrderScene scene, List<OrderItem> items, Tax tax) {
    int digits = OfferVersion.digitsOf(scene.account().currency());
    BigDecimal nothing = BigDecimal.ZERO.setScale(digits);
    Money zero = new Money(nothing, nothing);
    Calculator calculator =
        new Calculator(scene, tax, scene.account().period(scene.now()), digits, zero);
    List<Row> rows =
        items.stream().filter(item -> hasAPrice(scene, item)).map(calculator::row).toList();
    return new PricePreview(rows, sum(rows, Row::now, zero), sum(rows, Row::monthly, zero));
  }

  public boolean asksTheSameAs(PricePreview other) {
    return amounts().equals(other.amounts());
  }

  private List<List<Object>> amounts() {
    return rows.stream().map(row -> List.<Object>of(row.item(), row.now(), row.monthly())).toList();
  }

  private static boolean hasAPrice(OrderScene scene, OrderItem item) {
    return switch (item.action()) {
      case ADD, MODIFY -> scene.offer(item) != null;
      case DELETE -> true;
      case NO_CHANGE, SET_STATE -> false;
    };
  }

  private static Money sum(List<Row> rows, Function<Row, Money> which, Money zero) {
    return rows.stream().map(which).reduce(zero, Money::plus);
  }
}
