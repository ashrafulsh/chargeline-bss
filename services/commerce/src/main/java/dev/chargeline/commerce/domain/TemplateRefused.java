package dev.chargeline.commerce.domain;

import java.util.List;

public final class TemplateRefused extends RuntimeException {

  public enum Reason {
    UNKNOWN("There is no such template."),
    TYPE_UNKNOWN("There is no message of this type."),
    EXISTS("This message has a text for this channel already. Change that one."),
    CHANGED("Somebody changed this template in the meantime."),
    INVALID("Some texts are not possible.");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }

  private final Reason reason;
  private final transient List<Fault> faults;

  public TemplateRefused(Reason reason) {
    this(reason, List.of());
  }

  TemplateRefused(Reason reason, List<Fault> faults) {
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
