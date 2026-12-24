package dev.chargeline.commerce.domain;

import java.util.Locale;

public record ContactValue(ContactKind kind, String text, PostalAddress address) {

  public static ContactValue of(ContactKind kind, String text, PostalAddress address) {
    return new ContactValue(
        kind,
        text == null
            ? null
            : kind == ContactKind.PHONE ? text.replaceAll("[ ()-]", "") : text.strip(),
        address);
  }

  public String searchText() {
    return switch (kind) {
      case EMAIL -> text.toLowerCase(Locale.ROOT);
      case PHONE -> "phone " + text;
      case ADDRESS -> null;
    };
  }

  public String shown() {
    return switch (kind) {
      case EMAIL -> Disguise.email(searchText());
      case PHONE -> Disguise.phone(text);
      case ADDRESS -> Disguise.address(address);
    };
  }

  public String revealed() {
    return kind == ContactKind.ADDRESS
        ? String.join("\n", address.lines())
            + "\n"
            + address.postalCode()
            + " "
            + address.city()
            + "\n"
            + address.country()
        : text;
  }
}
