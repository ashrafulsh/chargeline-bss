package dev.chargeline.mediation.domain;

import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;

final class WholeNumber {

  private static final Pattern FORM = Pattern.compile("-?[0-9]{1,19}");

  private WholeNumber() {}

  static Optional<BigInteger> of(String text) {
    return text != null && FORM.matcher(text).matches()
        ? Optional.of(new BigInteger(text))
        : Optional.empty();
  }
}
