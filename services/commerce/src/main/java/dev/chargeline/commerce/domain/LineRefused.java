package dev.chargeline.commerce.domain;

import java.util.List;
import java.util.UUID;

public final class LineRefused extends RuntimeException {

  public enum Reason {
    UNKNOWN("There is no such line."),
    ACCOUNT_UNKNOWN("There is no such account."),
    INVALID("Some values are not possible."),
    CHANGED("Somebody changed this in the meantime."),
    NOT_ALLOWED("The state of the line does not allow this."),
    REASON_SET("The line is already suspended for this reason."),
    REASON_NOT_SET("The line is not suspended for this reason."),
    REASON_NOT_YOURS("Only billing sets and lifts this reason."),
    END_REACHED("The end of this line has come. It can no longer be taken back."),
    CHANGE_WAITS("Another offer is already waiting to start on this line."),
    TOO_MANY_ADDONS("A line has at most 20 add-ons at one time."),
    OFFER_NEEDED("An offer needs another one that would not be there."),
    NUMBER_NOT_AVAILABLE("This number is not free, or your hold on it has ended."),
    SIM_NOT_AVAILABLE("This SIM card is not free."),
    ACCESS_NOT_AVAILABLE("Another line already uses this access."),
    ACCOUNT_CLOSED("A closed account gets no line. Open another account."),
    IMPORT_INVALID("Nothing was imported. Correct these lines and send the file again."),
    ACTIVATION_AWAY("Nothing can be switched in the network at present.");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }

  public record Line(UUID id, String name) {}

  private final Reason reason;
  private final transient List<Fault> faults;
  private final transient List<Line> lines;
  private final SubscriptionState state;

  public LineRefused(Reason reason) {
    this(reason, List.of(), List.of(), null);
  }

  private LineRefused(
      Reason reason, List<Fault> faults, List<Line> lines, SubscriptionState state) {
    super(reason.message);
    this.reason = reason;
    this.faults = List.copyOf(faults);
    this.lines = List.copyOf(lines);
    this.state = state;
  }

  public static LineRefused because(Reason reason, List<Fault> faults) {
    return new LineRefused(reason, faults, List.of(), null);
  }

  public static LineRefused needing(List<Line> lines) {
    return new LineRefused(Reason.OFFER_NEEDED, List.of(), lines, null);
  }

  static LineRefused in(SubscriptionState state) {
    return new LineRefused(Reason.NOT_ALLOWED, List.of(), List.of(), state);
  }

  public Reason reason() {
    return reason;
  }

  public List<Fault> faults() {
    return faults;
  }

  public List<Line> lines() {
    return lines;
  }

  public SubscriptionState state() {
    return state;
  }

  public List<LineAction> allowed() {
    return LineAction.allowedIn(state);
  }
}
