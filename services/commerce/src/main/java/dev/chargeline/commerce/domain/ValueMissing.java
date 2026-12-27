package dev.chargeline.commerce.domain;

public final class ValueMissing extends RuntimeException {

  ValueMissing(String placeholder) {
    super("There is no value for {{" + placeholder + "}}.");
  }
}
