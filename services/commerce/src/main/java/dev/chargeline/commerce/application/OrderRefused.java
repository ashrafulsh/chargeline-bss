package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Stock.Kept;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.PricePreview;
import java.util.List;
import java.util.UUID;

public final class OrderRefused extends RuntimeException {

  public enum Reason {
    UNKNOWN("There is no such order."),
    ACCOUNT_UNKNOWN("There is no such account."),
    ACCOUNT_CLOSED("A closed account gets no order. Open another account."),
    CHANGED("Somebody changed this in the meantime."),
    ITEMS_INVALID("Some items are not possible."),
    NOT_A_DRAFT("This order was sent already. It can no longer be changed."),
    NOT_HELD("This order does not wait for credit."),
    PRICE_NOT_SHOWN("Show the price first, then order."),
    PRICE_CHANGED("The price is not the one that was shown. Show it again, then order."),
    LINE_BUSY("Another order is working on this line. Wait until it is done."),
    LINE_WAITING("Another change waits for its day on this line."),
    NOT_POSSIBLE("This order is not possible as it is."),
    STAFF_ONLY("Ask us to end a line or to keep it. This is not done by an order of your own."),
    NOT_OPEN("This order is not open."),
    STATE_ORDER("What this order did is taken back by the opposite call, not by a cancel."),
    PAST_THE_RETURN("This order has gone too far to be taken back. End the line instead."),
    REPLACES_ANOTHER("The order to be replaced does not wait on one of these lines."),
    CASE_UNKNOWN("There is no such case."),
    CASE_CLOSED("Somebody has closed this case in the meantime."),
    REPAIR_NOT_ALLOWED("This repair does not fit this case."),
    REPAIR_INCOMPLETE("Something is missing for this repair.");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }

  private final Reason reason;
  private final transient List<Fault> faults;
  private final transient List<Kept> numbers;
  private final transient PricePreview shown;
  private final transient PricePreview current;
  private final UUID other;

  OrderRefused(Reason reason) {
    this(reason, List.of(), List.of(), null, null, null);
  }

  private OrderRefused(
      Reason reason,
      List<Fault> faults,
      List<Kept> numbers,
      PricePreview shown,
      PricePreview current,
      UUID other) {
    super(reason.message);
    this.reason = reason;
    this.faults = List.copyOf(faults);
    this.numbers = List.copyOf(numbers);
    this.shown = shown;
    this.current = current;
    this.other = other;
  }

  static OrderRefused items(List<Fault> faults) {
    return new OrderRefused(Reason.ITEMS_INVALID, faults, List.of(), null, null, null);
  }

  static OrderRefused repair(List<Fault> faults) {
    return new OrderRefused(Reason.REPAIR_INCOMPLETE, faults, List.of(), null, null, null);
  }

  static OrderRefused notPossible(List<Fault> faults, List<Kept> numbers) {
    return new OrderRefused(Reason.NOT_POSSIBLE, faults, numbers, null, null, null);
  }

  static OrderRefused priceChanged(PricePreview shown, PricePreview current) {
    return new OrderRefused(Reason.PRICE_CHANGED, List.of(), List.of(), shown, current, null);
  }

  static OrderRefused because(Reason reason, UUID other) {
    return new OrderRefused(reason, List.of(), List.of(), null, null, other);
  }

  public Reason reason() {
    return reason;
  }

  public List<Fault> faults() {
    return faults;
  }

  public List<Kept> numbers() {
    return numbers;
  }

  public PricePreview shown() {
    return shown;
  }

  public PricePreview current() {
    return current;
  }

  public UUID other() {
    return other;
  }
}
