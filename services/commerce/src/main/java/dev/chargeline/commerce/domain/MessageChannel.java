package dev.chargeline.commerce.domain;

public enum MessageChannel {
  EMAIL("An email", 10_000, ContactKind.EMAIL),
  SMS("An SMS", 480, ContactKind.PHONE);

  private final String shown;
  private final int longestBody;
  private final ContactKind contact;

  MessageChannel(String shown, int longestBody, ContactKind contact) {
    this.shown = shown;
    this.longestBody = longestBody;
    this.contact = contact;
  }

  String shown() {
    return shown;
  }

  int longestBody() {
    return longestBody;
  }

  public ContactKind contact() {
    return contact;
  }
}
