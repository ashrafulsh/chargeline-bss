package dev.chargeline.commerce.domain;

import java.util.List;
import java.util.UUID;

public final class CustomerRefused extends RuntimeException {

  public enum Same {
    EMAIL,
    DOCUMENT
  }

  public record Match(UUID id, String name, CustomerKind kind, CustomerState state, Same by) {}

  public enum Reason {
    UNKNOWN("There is no such customer, account or contact."),
    INVALID("Some values are not possible."),
    CHANGED("Somebody changed this in the meantime."),
    LOOKS_KNOWN("Another customer has the same email address or document."),
    PARENT_CYCLE("An organisation cannot be above itself."),
    CLOSED("This customer is closed."),
    NOT_CLOSED("Close the customer first. Only then its personal data can be erased."),
    HAS_ACCOUNT("Close all accounts of this customer first."),
    ERASED("The personal data of this customer is erased already."),
    NAME_DIFFERS("This is not the name of the customer."),
    CONTACT_PRIMARY("Make another contact of this kind the primary one first."),
    ACCOUNT_CLOSED("A closed account stays as it is. Open another one."),
    ACCOUNT_HAS_LINE("End the lines of this account first."),
    ACCOUNT_NOT_SETTLED(
        "An account is closed only after its final bill is settled. Set it to final billing first."),
    ACCOUNT_FIXED("Kind, currency and time zone of an account never change. Open another account."),
    REVEAL_LIMIT("You have read 30 hidden values within the last hour. Try again later.");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }

  private final Reason reason;
  private final transient List<Fault> faults;
  private final transient List<Match> matches;

  public CustomerRefused(Reason reason) {
    this(reason, List.of(), List.of());
  }

  private CustomerRefused(Reason reason, List<Fault> faults, List<Match> matches) {
    super(reason.message);
    this.reason = reason;
    this.faults = List.copyOf(faults);
    this.matches = List.copyOf(matches);
  }

  public static CustomerRefused because(List<Fault> faults) {
    return new CustomerRefused(Reason.INVALID, faults, List.of());
  }

  public static CustomerRefused looksLike(List<Match> matches) {
    return new CustomerRefused(Reason.LOOKS_KNOWN, List.of(), matches);
  }

  public Reason reason() {
    return reason;
  }

  public List<Fault> faults() {
    return faults;
  }

  public List<Match> matches() {
    return matches;
  }
}
