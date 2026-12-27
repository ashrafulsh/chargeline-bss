package dev.chargeline.charging.domain;

public enum Notice {
  OFFERS_CHANGED(Kind.REAUTHORIZATION),
  MONEY_CAME(Kind.REAUTHORIZATION),
  CAP_LIFTED(Kind.REAUTHORIZATION),
  LINE_ENDED(Kind.ABORT_CHARGING),
  LINE_BARRED(Kind.ABORT_CHARGING),
  ACCOUNT_CLOSED(Kind.ABORT_CHARGING);

  public enum Kind {
    REAUTHORIZATION,
    ABORT_CHARGING
  }

  private final Kind kind;

  Notice(Kind kind) {
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }
}
