package dev.chargeline.commerce.domain;

public final class Disguise {

  private static final String STARS = "***";
  private static final int DIGITS_LEFT = 3;

  private Disguise() {}

  public static String email(String address) {
    return address.substring(0, address.offsetByCodePoints(0, 1))
        + STARS
        + address.substring(address.lastIndexOf('@'));
  }

  public static String phone(String number) {
    return STARS + number.substring(number.length() - DIGITS_LEFT);
  }

  public static String address(PostalAddress address) {
    return String.join(", ", STARS, address.city(), address.country());
  }
}
