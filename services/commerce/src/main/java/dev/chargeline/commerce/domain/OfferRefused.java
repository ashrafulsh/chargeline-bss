package dev.chargeline.commerce.domain;

import java.util.List;

public final class OfferRefused extends RuntimeException {

  public enum Reason {
    UNKNOWN("There is no such offer or version."),
    CODE_TAKEN("Another offer has this code."),
    DRAFT_EXISTS("This offer has a draft already. Change that one."),
    FROZEN("This version is published. Start a new version to change the offer."),
    NOT_PUBLISHED("Only a published version can be retired."),
    CHANGED("Somebody changed this version in the meantime."),
    INVALID("Some values are not possible."),
    NOT_READY("This draft cannot be published yet.");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }

  private final Reason reason;
  private final transient List<Fault> faults;

  public OfferRefused(Reason reason) {
    this(reason, List.of());
  }

  public OfferRefused(Reason reason, List<Fault> faults) {
    super(reason.message);
    this.reason = reason;
    this.faults = List.copyOf(faults);
  }

  public Reason reason() {
    return reason;
  }

  public List<Fault> faults() {
    return faults;
  }
}
